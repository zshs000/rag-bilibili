import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import fs from "node:fs";
import http from "node:http";
import { fileURLToPath } from "node:url";
import { after, before, test } from "node:test";
import { chromium } from "playwright-core";

const probePath = fileURLToPath(new URL("./probe.mjs", import.meta.url));
const hasBrowser = [
  process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH,
  process.env.CHROME_PATH,
  process.env.EDGE_PATH,
  process.env.PROGRAMFILES && `${process.env.PROGRAMFILES}/Microsoft/Edge/Application/msedge.exe`,
  process.env["PROGRAMFILES(X86)"] && `${process.env["PROGRAMFILES(X86)"]}/Microsoft/Edge/Application/msedge.exe`,
  chromium.executablePath(),
].some((path) => path && fs.existsSync(path));
const browserTest = { skip: !hasBrowser };
let server;
let baseUrl;

before(async () => {
  server = http.createServer((request, response) => {
    if (request.url === "/slow") {
      return;
    }
    if (request.url === "/error") {
      request.socket.destroy();
      return;
    }
    response.setHeader("Content-Type", "text/html");
    const button = request.url === "/success"
      ? '<button class="bpx-player-ctrl-btn bpx-player-ctrl-subtitle">Subtitle</button>'
      : "";
    const controls = request.url === "/blocked" ? "" : '<div class="bpx-player-control-bottom-right"></div>';
    const blocked = request.url === "/blocked" || request.url === "/blocked-after-controls";
    const video = blocked ? "" : '<div class="bpx-player-video-area" style="width:100px;height:100px"></div>';
    const script = blocked ? `<script>
      const querySelector = document.querySelector.bind(document);
      let reads = 0;
      document.querySelector = selector => {
        if (selector === '.bpx-player-ctrl-btn.bpx-player-ctrl-subtitle'
            && ++reads >= ${request.url === "/blocked" ? 1 : 2}) { while (true) {} }
        return querySelector(selector);
      };
    </script>` : "";
    response.end(`<div id="bilibili-player">${video}${controls}${button}</div>${script}`);
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  baseUrl = `http://127.0.0.1:${server.address().port}`;
});

after(async () => {
  server.closeAllConnections();
  server.close();
  await once(server, "close");
});

async function runProbe(route, timeoutMs = 5000) {
  const environment = { ...process.env };
  environment.DEBUG = "pw:browser";
  for (const key of ["BILIBILI_SESSDATA", "BILIBILI_BILI_JCT", "BILIBILI_BUVID3"]) {
    delete environment[key];
  }
  // Match the CLI budget: browser work starts after Node loads Playwright.
  const preload = `await import(${JSON.stringify(new URL("./node_modules/playwright-core/index.mjs", import.meta.url).href)}); await new Promise(resolve => process.send("ready", resolve)); process.disconnect();`;
  const child = spawn(process.execPath,
    ["--import", `data:text/javascript,${encodeURIComponent(preload)}`, probePath,
      "--url", baseUrl + route, "--timeout-ms", String(timeoutMs)],
    { env: environment, windowsHide: true, stdio: ["ignore", "pipe", "pipe", "ipc"] });
  let stdout = "";
  let stderr = "";
  let started;
  let reported;
  let exited;
  child.on("exit", (code) => { exited = code; });
  child.on("message", () => { started = Date.now(); });
  child.stdout.on("data", (data) => { stdout += data; reported = Date.now(); });
  child.stderr.on("data", (data) => { stderr += data; });
  const watchdog = setTimeout(() => child.kill(), timeoutMs + 10000);
  try {
    const [code] = await once(child, "close");
    assert.notEqual(code, null, `probe failed to exit after cleanup (exit=${exited}): ${stdout} ${stderr}`);
    assert.ok(reported - started < timeoutMs + 500, `probe exceeded total budget: ${stdout} ${stderr}`);
    return { code, payload: JSON.parse(stdout.trim()) };
  } finally {
    clearTimeout(watchdog);
  }
}

test("reports the subtitle button and exits after closing the browser", browserTest, async () => {
  const result = await runProbe("/success");
  assert.equal(result.code, 0);
  assert.equal(result.payload.status, "HAS_SUBTITLE_BUTTON");
});

test("keeps the normal no-subtitle result at the deadline", browserTest, async () => {
  const result = await runProbe("/none");
  assert.equal(result.code, 0);
  assert.equal(result.payload.status, "NO_SUBTITLE_BUTTON");
});

test("returns JSON for navigation errors after launching the browser", browserTest, async () => {
  const result = await runProbe("/error");
  assert.equal(result.code, 1);
  assert.equal(result.payload.status, "UNKNOWN");
  assert.ok(result.payload.reason);
});

test("bounds navigation by the remaining total budget", browserTest, async () => {
  const result = await runProbe("/slow", 2000);
  assert.equal(result.code, 1);
  assert.equal(result.payload.status, "UNKNOWN");
  assert.equal(result.payload.reason, "probe timeout");
});

test("preserves no-subtitle when the deadline interrupts a later evaluation", browserTest, async () => {
  const result = await runProbe("/blocked-after-controls", 4000);
  assert.equal(result.code, 0);
  assert.equal(result.payload.status, "NO_SUBTITLE_BUTTON");
});

test("closes the browser when page script blocks evaluation", browserTest, async () => {
  const result = await runProbe("/blocked", 4000);
  assert.equal(result.code, 1);
  assert.equal(result.payload.status, "UNKNOWN");
  assert.equal(result.payload.reason, "probe timeout");
});
