import fs from "node:fs";
import { setTimeout as delay } from "node:timers/promises";
import { promisify } from "node:util";
import { chromium } from "playwright-core";

const writeStdout = promisify(process.stdout.write.bind(process.stdout));

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const current = argv[i];
    if (!current.startsWith("--")) {
      continue;
    }
    const key = current.slice(2);
    const next = argv[i + 1];
    if (!next || next.startsWith("--")) {
      args[key] = "true";
      continue;
    }
    args[key] = next;
    i += 1;
  }
  return args;
}

function printJson(payload) {
  return writeStdout(`${JSON.stringify(payload)}\n`);
}

function resolveExecutablePath() {
  const candidates = [
    process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH,
    process.env.CHROME_PATH,
    process.env.EDGE_PATH,
    process.env.PROGRAMFILES && `${process.env.PROGRAMFILES}\\Microsoft\\Edge\\Application\\msedge.exe`,
    process.env["PROGRAMFILES(X86)"] && `${process.env["PROGRAMFILES(X86)"]}\\Microsoft\\Edge\\Application\\msedge.exe`,
    process.env.PROGRAMFILES && `${process.env.PROGRAMFILES}\\Google\\Chrome\\Application\\chrome.exe`,
    process.env["PROGRAMFILES(X86)"] && `${process.env["PROGRAMFILES(X86)"]}\\Google\\Chrome\\Application\\chrome.exe`,
    process.env.LOCALAPPDATA && `${process.env.LOCALAPPDATA}\\Google\\Chrome\\Application\\chrome.exe`,
    "/usr/bin/microsoft-edge",
    "/usr/bin/microsoft-edge-stable",
    "/usr/bin/google-chrome",
    "/usr/bin/chromium",
    "/usr/bin/chromium-browser",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
    "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
    chromium.executablePath(),
  ].filter(Boolean);

  return candidates.find((candidate) => fs.existsSync(candidate)) || null;
}

function buildCookies() {
  const cookies = [];
  const pairs = [
    ["SESSDATA", process.env.BILIBILI_SESSDATA],
    ["bili_jct", process.env.BILIBILI_BILI_JCT],
    ["buvid3", process.env.BILIBILI_BUVID3],
  ];

  for (const [name, value] of pairs) {
    if (!value) {
      continue;
    }
    cookies.push({
      name,
      value,
      domain: ".bilibili.com",
      path: "/",
      httpOnly: false,
      secure: true,
    });
  }
  return cookies;
}

function remainingMillis(deadline) {
  const remaining = deadline - Date.now();
  if (remaining <= 0) {
    throw new Error("probe timeout");
  }
  return remaining;
}

async function withDeadline(operation, deadline) {
  let timer;
  try {
    return await Promise.race([
      operation,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error("probe timeout")), Math.max(0, deadline - Date.now()));
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}

async function detectSubtitleButton(page, deadline) {
  const selector = ".bpx-player-ctrl-btn.bpx-player-ctrl-subtitle";
  const controlAreaSelector = ".bpx-player-control-bottom-right";
  const playerSelector = "#bilibili-player";
  const videoAreaSelector = ".bpx-player-video-area";
  let controlAreaSeen = false;

  async function scan() {
    while (Date.now() < deadline) {
      try {
        const videoArea = page.locator(videoAreaSelector).first();
        if (await videoArea.count()) {
          await videoArea.hover({ force: true, timeout: remainingMillis(deadline) }).catch(() => {});
        }
      } catch {
        // ignore hover errors
      }

      if (Date.now() >= deadline) {
        break;
      }

      const state = await page.evaluate(
        ({ subtitleSelector, controlsSelector, playerSelectorInPage }) => ({
          hasSubtitleButton: !!document.querySelector(subtitleSelector),
          hasControlArea: !!document.querySelector(controlsSelector),
          hasPlayer: !!document.querySelector(playerSelectorInPage),
        }),
        {
          subtitleSelector: selector,
          controlsSelector: controlAreaSelector,
          playerSelectorInPage: playerSelector,
        },
      );
      if (state.hasSubtitleButton) {
        return {
          status: "HAS_SUBTITLE_BUTTON",
          reason: "subtitle button detected in player controls",
        };
      }

      if (state.hasPlayer && state.hasControlArea) {
        controlAreaSeen = true;
      }

      await delay(Math.min(350, Math.max(0, deadline - Date.now())));
    }
    return snapshotResult();
  }

  function snapshotResult() {
    if (controlAreaSeen) {
      return {
        status: "NO_SUBTITLE_BUTTON",
        reason: "player controls loaded but subtitle button not found",
      };
    }
    return {
      status: "UNKNOWN",
      reason: "player controls not fully ready before timeout",
    };
  }

  try {
    return await withDeadline(scan(), deadline);
  } catch (error) {
    if (Date.now() >= deadline && controlAreaSeen) {
      return snapshotResult();
    }
    throw error;
  }
}

async function openProbePage(browserServer, url, deadline) {
  const browser = await chromium.connect(browserServer.wsEndpoint(), {
    timeout: remainingMillis(deadline),
  });
  const context = await browser.newContext({
    userAgent:
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    viewport: { width: 1440, height: 900 },
  });
  const cookies = buildCookies();
  if (cookies.length > 0) {
    await context.addCookies(cookies);
  }
  const page = await context.newPage();
  await page.goto(url, {
    waitUntil: "domcontentloaded",
    timeout: remainingMillis(deadline),
  });
  return page;
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const url = args.url;
  const timeoutMs = Number(args["timeout-ms"] || "10000");

  if (!url) {
    await printJson({ status: "UNKNOWN", reason: "missing --url argument" });
    process.exitCode = 1;
    return;
  }

  if (!Number.isFinite(timeoutMs) || timeoutMs <= 0) {
    await printJson({ status: "UNKNOWN", reason: "invalid --timeout-ms argument" });
    process.exitCode = 1;
    return;
  }

  const executablePath = resolveExecutablePath();
  if (!executablePath) {
    await printJson({ status: "UNKNOWN", reason: "no Chromium/Chrome/Edge executable found" });
    process.exitCode = 1;
    return;
  }

  const deadline = Date.now() + timeoutMs;
  let browserServer;
  try {
    browserServer = await chromium.launchServer({
      headless: true,
      executablePath,
      host: "127.0.0.1",
      timeout: remainingMillis(deadline),
    });

    const page = await withDeadline(openProbePage(browserServer, url, deadline), deadline);
    const result = await detectSubtitleButton(page, deadline);
    await printJson(result);
  } catch (error) {
    await printJson({
      status: "UNKNOWN",
      reason: Date.now() >= deadline ? "probe timeout" : error?.message || "probe failed",
    });
    process.exitCode = 1;
  } finally {
    if (browserServer) {
      // Emit the result before process cleanup, which can block on Windows.
      await browserServer.kill();
    }
  }
}

await main();
