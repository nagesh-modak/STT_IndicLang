import "dotenv/config";
import crypto from "node:crypto";
import http from "node:http";
import express from "express";
import twilio from "twilio";
import { WebSocket, WebSocketServer } from "ws";

const REQUIRED_ENV = [
  "PUBLIC_BASE_URL",
  "BACKEND_DEMO_KEY",
  "TWILIO_ACCOUNT_SID",
  "TWILIO_API_KEY_SID",
  "TWILIO_API_KEY_SECRET",
  "TWILIO_AUTH_TOKEN",
  "TWILIO_TWIML_APP_SID",
  "TWILIO_CALLER_ID",
  "SARVAM_API_KEY",
];

const missingEnvironment = REQUIRED_ENV.filter((name) => !process.env[name]);
if (missingEnvironment.length > 0) {
  throw new Error(`Missing required environment variables: ${missingEnvironment.join(", ")}`);
}

const PORT = Number(process.env.PORT || 8080);
const PUBLIC_BASE_URL = process.env.PUBLIC_BASE_URL.replace(/\/$/, "");
const VALIDATE_TWILIO_SIGNATURES =
  process.env.VALIDATE_TWILIO_SIGNATURES !== "false";
const SESSION_TTL_MS = 60 * 60 * 1000;
const MAX_BUFFERED_AUDIO_MESSAGES = 100;
const MAX_LOCAL_AUDIO_MESSAGE_BYTES = 64 * 1024;
const TOKEN_CLOCK_SKEW_SECONDS = 120;
const ALLOWED_MODES = new Set([
  "transcribe",
  "translate",
  "translit",
  "codemix",
  "verbatim",
]);

if (!PUBLIC_BASE_URL.startsWith("https://")) {
  throw new Error("PUBLIC_BASE_URL must begin with https://");
}

const publicWebSocketBase = PUBLIC_BASE_URL.replace(/^https:/, "wss:");
const twilioClient = twilio(process.env.TWILIO_ACCOUNT_SID, process.env.TWILIO_AUTH_TOKEN);
const sessions = new Map();
const app = express();
app.set("trust proxy", true);
app.use(express.json({ limit: "32kb" }));
app.use(express.urlencoded({ extended: false }));

function logEvent(event, details = {}) {
  console.log(JSON.stringify({
    timestamp: new Date().toISOString(),
    event,
    ...details,
  }));
}

function sessionRef(session) {
  return session?.id?.slice(0, 8) || "unknown";
}

function decodeTokenTiming(token) {
  try {
    const payload = JSON.parse(Buffer.from(token.split(".")[1], "base64url").toString("utf8"));
    return {
      issuedAt: payload.iat || null,
      notBefore: payload.nbf || null,
      expiresAt: payload.exp || null,
    };
  } catch {
    return { issuedAt: null, notBefore: null, expiresAt: null };
  }
}

app.get("/health", (_request, response) => {
  response.json({ ok: true });
});

app.get("/api/twilio-auth-check", requireDemoKey, async (_request, response) => {
  response.set("Cache-Control", "no-store");
  try {
    await twilioClient.conferences.list({ limit: 1 });
    response.json({ ok: true });
  } catch (error) {
    response.status(502).json({
      ok: false,
      status: error.status || null,
      code: error.code || null,
    });
  }
});

app.post("/api/mobile-session", requireDemoKey, (request, response) => {
  const identity = sanitizeIdentity(request.body.identity);
  const languageCode = sanitizeLanguage(request.body.languageCode);
  const mode = ALLOWED_MODES.has(request.body.mode)
    ? request.body.mode
    : "transcribe";

  if (!identity) {
    response.status(400).json({ error: "A valid device identity is required." });
    return;
  }

  const sessionId = crypto.randomUUID();
  const captionToken = crypto.randomBytes(32).toString("hex");
  sessions.set(sessionId, {
    id: sessionId,
    captionToken,
    languageCode,
    mode,
    createdAt: Date.now(),
    captionClients: new Set(),
    mediaSockets: new Set(),
    conferenceName: `captions-${sessionId}`,
  });

  const AccessToken = twilio.jwt.AccessToken;
  const VoiceGrant = AccessToken.VoiceGrant;
  const token = new AccessToken(
    process.env.TWILIO_ACCOUNT_SID,
    process.env.TWILIO_API_KEY_SID,
    process.env.TWILIO_API_KEY_SECRET,
    {
      identity,
      ttl: 3600,
      // Allow for small time differences between this machine and Twilio's
      // geographically distributed signaling nodes.
      nbf: Math.floor(Date.now() / 1000) - TOKEN_CLOCK_SKEW_SECONDS,
    },
  );
  token.addGrant(
    new VoiceGrant({
      outgoingApplicationSid: process.env.TWILIO_TWIML_APP_SID,
      incomingAllow: false,
    }),
  );

  const captionWebSocketUrl = new URL("/captions", publicWebSocketBase);
  captionWebSocketUrl.searchParams.set("sessionId", sessionId);
  captionWebSocketUrl.searchParams.set("token", captionToken);

  const signedToken = token.toJwt();
  const tokenTiming = decodeTokenTiming(signedToken);
  logEvent("mobile_session_created", {
    session: sessionId.slice(0, 8),
    languageCode,
    mode,
    tokenIssuedAt: tokenTiming.issuedAt,
    tokenNotBefore: tokenTiming.notBefore,
    tokenExpiresAt: tokenTiming.expiresAt,
  });

  response.json({
    accessToken: signedToken,
    sessionId,
    captionWebSocketUrl: captionWebSocketUrl.toString(),
  });
});

app.post("/api/call-participant", requireDemoKey, async (request, response) => {
  const session = sessions.get(String(request.body.sessionId || ""));
  const destination = normalizeE164(request.body.phoneNumber);
  const initial = request.body.initial === true;
  if (!session || !destination) {
    response.status(400).json({ error: "Invalid call session or phone number." });
    return;
  }

  try {
    const participant = await twilioClient
      .conferences(session.conferenceName)
      .participants
      .create({
        from: process.env.TWILIO_CALLER_ID,
        to: destination,
        endConferenceOnExit: false,
        ...(initial ? {
          statusCallback: `${PUBLIC_BASE_URL}/twilio/call-status?sessionId=${encodeURIComponent(session.id)}`,
          statusCallbackEvent: ["initiated", "ringing", "answered", "completed"],
        } : {}),
      });
    if (initial) session.initialParticipantCallSid = participant.callSid;
    logEvent("conference_participant_added", {
      session: sessionRef(session),
      participant: participant.callSid,
      initial,
    });
    response.json({ ok: true });
  } catch (error) {
    console.error("Could not add conference participant:", error.message);
    response.status(502).json({
      error: error.code ? `Could not call that participant (Twilio ${error.code}).`
        : "Could not call that participant.",
    });
  }
});

app.post("/twiml/voice", validateTwilioHttpRequest, (request, response) => {
  const sessionId = String(request.body.CaptionSessionId || "");
  const destination = normalizeE164(request.body.To);
  const session = sessions.get(sessionId);

  if (!session || !destination) {
    logEvent("twiml_rejected", {
      session: sessionId.slice(0, 8) || "missing",
      hasSession: Boolean(session),
      hasValidDestination: Boolean(destination),
    });
    response.status(400).type("text/plain").send("Invalid call session or destination.");
    return;
  }

  logEvent("twiml_requested", { session: sessionRef(session) });
  const twiml = new twilio.twiml.VoiceResponse();
  const start = twiml.start();
  const stream = start.stream({
    url: `${publicWebSocketBase}/twilio-media`,
    // The client microphone and the audio heard by the client arrive on separate tracks.
    track: "both_tracks",
  });
  stream.parameter({ name: "CaptionSessionId", value: sessionId });

  const dial = twiml.dial();
  dial.conference(
    {
      startConferenceOnEnter: true,
      endConferenceOnExit: true,
      beep: false,
    },
    session.conferenceName,
  );

  response.type("text/xml").send(twiml.toString());
});

app.post("/twilio/call-status", validateTwilioHttpRequest, (request, response) => {
  const session = sessions.get(String(request.query.sessionId || ""));
  const callSid = String(request.body.CallSid || "");
  const status = String(request.body.CallStatus || "");
  if (!session || !callSid ||
      (session.initialParticipantCallSid && session.initialParticipantCallSid !== callSid)) {
    response.sendStatus(200);
    return;
  }
  if (!session.initialParticipantCallSid) session.initialParticipantCallSid = callSid;
  logEvent("initial_participant_status", {
    session: sessionRef(session),
    participant: callSid,
    status,
    errorCode: request.body.ErrorCode || null,
  });
  broadcast(session, { type: "call_status", status });
  response.sendStatus(200);
});

app.use((error, _request, response, _next) => {
  console.error(error);
  response.status(500).json({ error: "Unexpected server error." });
});

const server = http.createServer(app);
const captionWebSocketServer = new WebSocketServer({ noServer: true });
const mediaWebSocketServer = new WebSocketServer({ noServer: true });
const localTranscriptionWebSocketServer = new WebSocketServer({ noServer: true });

server.on("upgrade", (request, socket, head) => {
  const requestUrl = new URL(request.url, PUBLIC_BASE_URL);

  if (requestUrl.pathname === "/captions") {
    const session = sessions.get(requestUrl.searchParams.get("sessionId"));
    const token = requestUrl.searchParams.get("token");
    const demoKey = request.headers["x-demo-key"];

    if (
      !session ||
      !safeEqual(token, session.captionToken) ||
      !safeEqual(demoKey, process.env.BACKEND_DEMO_KEY)
    ) {
      rejectUpgrade(socket, 401, "Unauthorized");
      return;
    }

    captionWebSocketServer.handleUpgrade(request, socket, head, (webSocket) => {
      captionWebSocketServer.emit("connection", webSocket, request, session);
    });
    return;
  }

  if (requestUrl.pathname === "/twilio-media") {
    if (!isValidTwilioWebSocketRequest(request)) {
      rejectUpgrade(socket, 403, "Invalid Twilio signature");
      return;
    }

    mediaWebSocketServer.handleUpgrade(request, socket, head, (webSocket) => {
      mediaWebSocketServer.emit("connection", webSocket, request);
    });
    return;
  }

  if (requestUrl.pathname === "/local-transcription") {
    if (!safeEqual(request.headers["x-demo-key"], process.env.BACKEND_DEMO_KEY)) {
      rejectUpgrade(socket, 401, "Unauthorized");
      return;
    }
    const languageCode = sanitizeLanguage(requestUrl.searchParams.get("languageCode"));
    const mode = ALLOWED_MODES.has(requestUrl.searchParams.get("mode"))
      ? requestUrl.searchParams.get("mode")
      : "transcribe";
    const speechOnly = requestUrl.searchParams.get("speechOnly") === "true";

    localTranscriptionWebSocketServer.handleUpgrade(request, socket, head, (webSocket) => {
      localTranscriptionWebSocketServer.emit(
        "connection",
        webSocket,
        request,
        { languageCode, mode, speechOnly },
      );
    });
    return;
  }

  rejectUpgrade(socket, 404, "Not found");
});

captionWebSocketServer.on("connection", (webSocket, _request, session) => {
  session.captionClients.add(webSocket);
  logEvent("caption_socket_connected", { session: sessionRef(session) });
  sendJson(webSocket, { type: "ready", sessionId: session.id });

  webSocket.on("close", () => {
    session.captionClients.delete(webSocket);
    logEvent("caption_socket_closed", { session: sessionRef(session) });
  });
});

localTranscriptionWebSocketServer.on(
  "connection",
  (clientSocket, _request, { languageCode, mode, speechOnly }) => {
    const sarvamSocket = new WebSocket(
      `wss://api.sarvam.ai/speech-to-text-realtime/ws?${new URLSearchParams({
        language_code: languageCode,
        model: "saaras:v4",
        mode,
        encoding: "linear16",
        sample_rate: "16000",
        stream_type: "fast",
        endpointing: speechOnly ? "manual" : "vad",
        ...(speechOnly ? {} : { silence_duration_ms: "500" }),
      }).toString()}`,
      { headers: { "api-subscription-key": process.env.SARVAM_API_KEY } },
    );
    const bufferedAudio = [];
    let closed = false;
    let audioSecondsSent = 0;
    let endTimeout;

    const forwardAudio = (audio) => {
      sendAudio(sarvamSocket, audio);
      audioSecondsSent += Buffer.from(audio, "base64").length / 32_000;
    };

    const closeSarvam = () => {
      if (closed) return;
      closed = true;
      if (sarvamSocket.readyState === WebSocket.OPEN) {
        sarvamSocket.send(JSON.stringify({ event: "end" }));
        endTimeout = setTimeout(() => sarvamSocket.close(1000, "Local transcription stopped"), 5_000);
      } else if (sarvamSocket.readyState === WebSocket.CONNECTING) {
        sarvamSocket.terminate();
      }
    };

    sarvamSocket.on("open", () => {
      logEvent("local_sarvam_stream_connected", { languageCode, mode });
      sendJson(clientSocket, { type: "ready", speechOnly });
      for (const audio of bufferedAudio.splice(0)) forwardAudio(audio);
    });
    sarvamSocket.on("message", (rawMessage) => {
      const message = parseJson(rawMessage);
      if (!message) return;
      const eventType = String(message.type || message.event || "");
      if (eventType === "session.end") {
        logEvent("local_sarvam_usage", {
          speechOnly,
          audioSecondsSent: Number(audioSecondsSent.toFixed(2)),
          billedAudioSeconds: message.audio_duration_s ?? null,
        });
        if (closed) sarvamSocket.close(1000, "Local transcription stopped");
        return;
      }
      if (eventType === "error") {
        sendJson(clientSocket, {
          type: "error",
          message: message.message || "Sarvam live transcription failed.",
        });
        return;
      }
      const text = String(
        message.transcript ?? message.text ?? message.data?.transcript ?? message.data?.text ?? "",
      ).trim();
      if (!text) return;
      sendJson(clientSocket, {
        type: eventType.endsWith(".final") || message.is_final === true || message.isFinal === true
          ? "final"
          : "partial",
        text,
        language: message.language ?? message.language_code ?? message.data?.language_code ?? null,
      });
    });
    sarvamSocket.on("error", (error) => {
      console.error("Local Sarvam stream error:", error.message);
      sendJson(clientSocket, { type: "error", message: "Sarvam connection failed." });
    });
    sarvamSocket.on("close", () => {
      closed = true;
      clearTimeout(endTimeout);
      logEvent("local_sarvam_stream_closed", {
        languageCode,
        mode,
        speechOnly,
        audioSecondsSent: Number(audioSecondsSent.toFixed(2)),
      });
      if (clientSocket.readyState === WebSocket.OPEN) clientSocket.close(1000, "Sarvam closed");
    });

    clientSocket.on("message", (rawMessage) => {
      const message = parseJson(rawMessage);
      if (!message) return;
      if (speechOnly && ["speech_start", "speech_end", "ping"].includes(message.event)) {
        if (sarvamSocket.readyState === WebSocket.OPEN) {
          sarvamSocket.send(JSON.stringify({ event: message.event }));
        }
        return;
      }
      if (message.event !== "audio_input" || typeof message.audio !== "string") return;
      if (message.audio.length > MAX_LOCAL_AUDIO_MESSAGE_BYTES) {
        clientSocket.close(1009, "Audio message too large");
        return;
      }
      if (sarvamSocket.readyState === WebSocket.OPEN) {
        forwardAudio(message.audio);
      } else if (sarvamSocket.readyState === WebSocket.CONNECTING &&
          bufferedAudio.length < MAX_BUFFERED_AUDIO_MESSAGES) {
        bufferedAudio.push(message.audio);
      }
    });
    clientSocket.on("close", closeSarvam);
    clientSocket.on("error", closeSarvam);
  },
);

mediaWebSocketServer.on("connection", (twilioSocket) => {
  let session = null;
  const sarvamStreams = new Map();

  twilioSocket.on("message", (rawMessage) => {
    let message;
    try {
      message = JSON.parse(rawMessage.toString());
    } catch {
      return;
    }

    if (message.event === "start") {
      const sessionId =
        message.start?.customParameters?.CaptionSessionId ||
        message.start?.customParameters?.captionSessionId;
      session = sessions.get(sessionId);
      if (!session) {
        twilioSocket.close(1008, "Unknown caption session");
        return;
      }
      session.mediaSockets.add(twilioSocket);
      logEvent("twilio_media_started", { session: sessionRef(session) });
      broadcast(session, { type: "media_started" });
      return;
    }

    if (message.event === "media" && session) {
      const track = message.media?.track;
      const audio = message.media?.payload;
      if (!audio || (track !== "outbound" && track !== "inbound")) return;

      let sarvamStream = sarvamStreams.get(track);
      if (!sarvamStream) {
        sarvamStream = createSarvamStream(session, track);
        sarvamStreams.set(track, sarvamStream);
      }
      sarvamStream.pushAudio(audio);
      return;
    }

    if (message.event === "stop") {
      closeSarvamStreams(sarvamStreams);
    }
  });

  twilioSocket.on("close", () => {
    closeSarvamStreams(sarvamStreams);
    if (session) {
      session.mediaSockets.delete(twilioSocket);
      logEvent("twilio_media_closed", { session: sessionRef(session) });
      broadcast(session, { type: "call_ended" });
    }
  });

  twilioSocket.on("error", (error) => {
    console.error("Twilio media WebSocket error:", error.message);
  });
});

function createSarvamStream(session, track) {
  const query = new URLSearchParams({
    language_code: session.languageCode,
    model: "saaras:v4",
    mode: session.mode,
    encoding: "mulaw",
    sample_rate: "8000",
    stream_type: "fast",
    endpointing: "vad",
    silence_duration_ms: "500",
  });
  const socket = new WebSocket(
    `wss://api.sarvam.ai/speech-to-text-realtime/ws?${query.toString()}`,
    {
      headers: {
        "api-subscription-key": process.env.SARVAM_API_KEY,
      },
    },
  );
  const bufferedAudio = [];
  let closed = false;

  socket.on("open", () => {
    logEvent("sarvam_stream_connected", {
      session: sessionRef(session),
      track,
      languageCode: session.languageCode,
      mode: session.mode,
    });
    for (const audio of bufferedAudio.splice(0)) {
      sendAudio(socket, audio);
    }
  });

  socket.on("message", (rawMessage) => {
    let message;
    try {
      message = JSON.parse(rawMessage.toString());
    } catch {
      return;
    }

    const eventType = String(message.type || message.event || "");
    if (eventType === "error") {
      broadcast(session, {
        type: "error",
        message: message.message || "Sarvam streaming transcription failed.",
      });
      return;
    }

    const text = String(
      message.transcript ??
        message.text ??
        message.data?.transcript ??
        message.data?.text ??
        "",
    ).trim();
    if (!text) return;

    const isFinal =
      eventType === "transcript.final" ||
      eventType.endsWith(".final") ||
      message.is_final === true ||
      message.isFinal === true;

    broadcast(session, {
      type: "caption",
      speaker: track === "inbound" ? "you" : "caller",
      text,
      isFinal,
      language:
        message.language ||
        message.language_code ||
        message.languageCode ||
        message.data?.language ||
        message.data?.language_code ||
        null,
    });
  });

  socket.on("error", (error) => {
    console.error(`Sarvam ${track} stream error:`, error.message);
    broadcast(session, {
      type: "error",
      message: `Sarvam ${track} stream failed: ${error.message}`,
    });
  });

  socket.on("close", () => {
    closed = true;
    logEvent("sarvam_stream_closed", {
      session: sessionRef(session),
      track,
    });
  });

  return {
    pushAudio(audio) {
      if (closed) return;
      if (socket.readyState === WebSocket.OPEN) {
        sendAudio(socket, audio);
      } else if (bufferedAudio.length < MAX_BUFFERED_AUDIO_MESSAGES) {
        bufferedAudio.push(audio);
      }
    },
    close() {
      closed = true;
      if (socket.readyState === WebSocket.OPEN) {
        socket.send(JSON.stringify({ event: "end" }));
        socket.close(1000, "Call ended");
      } else if (socket.readyState === WebSocket.CONNECTING) {
        socket.terminate();
      }
    },
  };
}

function parseJson(rawMessage) {
  try {
    return JSON.parse(rawMessage.toString());
  } catch {
    return null;
  }
}

function sendAudio(socket, audio) {
  socket.send(JSON.stringify({ event: "audio_input", audio }));
}

function closeSarvamStreams(streams) {
  for (const stream of streams.values()) stream.close();
  streams.clear();
}

function broadcast(session, message) {
  const serialized = JSON.stringify(message);
  for (const client of session.captionClients) {
    if (client.readyState === WebSocket.OPEN) client.send(serialized);
  }
}

function sendJson(webSocket, value) {
  if (webSocket.readyState === WebSocket.OPEN) {
    webSocket.send(JSON.stringify(value));
  }
}

function requireDemoKey(request, response, next) {
  if (!safeEqual(request.get("X-Demo-Key"), process.env.BACKEND_DEMO_KEY)) {
    response.status(401).json({ error: "Invalid demo key." });
    return;
  }
  next();
}

function validateTwilioHttpRequest(request, response, next) {
  if (!VALIDATE_TWILIO_SIGNATURES) {
    next();
    return;
  }
  const signature = request.get("X-Twilio-Signature") || "";
  const publicUrl = `${PUBLIC_BASE_URL}${request.originalUrl}`;
  if (
    !twilio.validateRequest(
      process.env.TWILIO_AUTH_TOKEN,
      signature,
      publicUrl,
      request.body,
    )
  ) {
    response.status(403).type("text/plain").send("Invalid Twilio signature.");
    return;
  }
  next();
}

function isValidTwilioWebSocketRequest(request) {
  if (!VALIDATE_TWILIO_SIGNATURES) return true;
  const signature = String(request.headers["x-twilio-signature"] || "");
  const publicUrl = `${publicWebSocketBase}${request.url}`;
  return twilio.validateRequest(
    process.env.TWILIO_AUTH_TOKEN,
    signature,
    publicUrl,
    {},
  );
}

function sanitizeIdentity(value) {
  const identity = String(value || "").replace(/[^A-Za-z0-9_]/g, "").slice(0, 64);
  return identity || null;
}

function sanitizeLanguage(value) {
  const language = String(value || "auto").trim();
  return /^[A-Za-z]{2,3}(?:-[A-Za-z]{2})?$/.test(language) ||
    language === "auto"
    ? language
    : "auto";
}

function normalizeE164(value) {
  const normalized = String(value || "").replace(/[\s()-]/g, "");
  return /^\+[1-9]\d{7,14}$/.test(normalized) ? normalized : null;
}

function safeEqual(left, right) {
  if (typeof left !== "string" || typeof right !== "string") return false;
  const leftBuffer = Buffer.from(left);
  const rightBuffer = Buffer.from(right);
  return (
    leftBuffer.length === rightBuffer.length &&
    crypto.timingSafeEqual(leftBuffer, rightBuffer)
  );
}

function rejectUpgrade(socket, statusCode, message) {
  socket.write(
    `HTTP/1.1 ${statusCode} ${message}\r\nConnection: close\r\n\r\n`,
  );
  socket.destroy();
}

setInterval(() => {
  const oldestAllowed = Date.now() - SESSION_TTL_MS;
  for (const [sessionId, session] of sessions) {
    if (
      session.createdAt < oldestAllowed &&
      session.captionClients.size === 0 &&
      session.mediaSockets.size === 0
    ) {
      sessions.delete(sessionId);
    }
  }
}, 5 * 60 * 1000).unref();

server.listen(PORT, () => {
  logEvent("backend_started", {
    port: PORT,
    publicBaseUrl: PUBLIC_BASE_URL,
    twilioSignatureValidation: VALIDATE_TWILIO_SIGNATURES,
  });
});
