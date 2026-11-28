import fs from "node:fs";
import http from "node:http";
import net from "node:net";
import path from "node:path";
import { fileURLToPath } from "node:url";

const dir = path.dirname(fileURLToPath(import.meta.url));
process.env.NODE_ENV = "production";
process.chdir(dir);

const port = parseInt(process.env.PORT, 10) || 3000;
const hostname = process.env.HOSTNAME || "0.0.0.0";
const chatTarget = process.env.WS_CHAT_WS_URL || "ws://wind-station-chat:8080";

const required = JSON.parse(
  fs.readFileSync(path.join(dir, ".next", "required-server-files.json"), "utf8")
);
const nextConfig = required.config;
process.env.__NEXT_PRIVATE_STANDALONE_CONFIG = JSON.stringify(nextConfig);

const realCreateServer = http.createServer;
let appServer = null;
http.createServer = (...args) => {
  const server = realCreateServer(...args);
  appServer = server;
  return server;
};

await import("next");
const { startServer } = await import("next/dist/server/lib/start-server.js");
await startServer({
  dir,
  isDev: false,
  config: nextConfig,
  hostname,
  port,
  allowRetry: false
});
http.createServer = realCreateServer;

if (!appServer) {
  console.error("wind-station web: could not attach to the http server");
  process.exit(1);
}

function tunnel(req, socket, head) {
  let target;
  try {
    target = new URL(req.url, "http://localhost");
  } catch (err) {
    socket.destroy();
    return;
  }
  if (target.pathname !== "/api/chat/ws") {
    socket.destroy();
    return;
  }
  const upstream = new URL(chatTarget);
  const hostHeader = upstream.hostname + (upstream.port ? ":" + upstream.port : "");
  const conn = net.connect(Number(upstream.port || 80), upstream.hostname, () => {
    const lines = [req.method + " " + req.url + " HTTP/1.1"];
    for (let i = 0; i < req.rawHeaders.length; i += 2) {
      const key = req.rawHeaders[i];
      const value = req.rawHeaders[i + 1];
      if (key.toLowerCase() === "host") {
        lines.push("Host: " + hostHeader);
      } else {
        lines.push(key + ": " + value);
      }
    }
    conn.write(lines.join("\r\n") + "\r\n\r\n");
    if (head && head.length) {
      conn.write(head);
    }
    socket.pipe(conn);
    conn.pipe(socket);
  });
  conn.on("error", () => socket.destroy());
  socket.on("error", () => conn.destroy());
}

appServer.removeAllListeners("upgrade");
appServer.on("upgrade", tunnel);
console.log("wind-station web listening on " + hostname + ":" + port);
