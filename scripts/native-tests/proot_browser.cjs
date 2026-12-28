// Run inside an isolated Linux guest with Node and Playwright installed.
// node proot_browser.cjs <firefox|chromium> <executable> [--use-shm]
// For a custom playwright-core installation, set PLAYWRIGHT_MODULE to its directory.
const assert = require("node:assert/strict");
const playwright = require(process.env.PLAYWRIGHT_MODULE || "playwright");

async function verifyPage(context, index) {
    const page = await context.newPage();
    page.setDefaultTimeout(15000);
    await page.setContent("<main><h1>Offline check</h1><p>Loading</p></main>");
    const value = await page.evaluate(i => {
        const node = document.querySelector("p");
        node.textContent = String(i * 2 + 30);
        return node.textContent;
    }, index);
    assert.equal(value, String(index * 2 + 30));
    const png = await page.screenshot();
    assert.equal(png.toString("hex", 0, 8), "89504e470d0a1a0a");
    assert.ok(png.length > 256);
    await page.close();
}

async function run() {
    const [engine, executablePath, option] = process.argv.slice(2);
    assert.ok(["firefox", "chromium"].includes(engine) && executablePath);
    assert.ok(!option || (option === "--use-shm" && engine === "chromium"));
    const launch = { executablePath, headless: true, timeout: 30000 };
    if (option) launch.ignoreDefaultArgs = ["--disable-dev-shm-usage"];
    if (engine === "firefox") {
        launch.firefoxUserPrefs = {
            "network.captive-portal-service.enabled": false,
            "network.connectivity-service.enabled": false,
            "app.update.enabled": false,
            "datareporting.healthreport.uploadEnabled": false,
        };
    }
    const browser = await playwright[engine].launch(launch);
    try {
        for (let i = 0; i < 3; ++i) {
            const context = await browser.newContext({offline: true, viewport: {width: 360, height: 240}});
            await context.route("**/*", request => request.abort());
            await Promise.all([0, 1].map(j => verifyPage(context, i * 2 + j)));
            await context.close();
        }
        assert.ok(browser.isConnected());
    } finally {
        await browser.close();
    }
    console.log("PASS", engine, browser.version(), option || "default", "6 pages");
}

// An early browser crash can leave an unresolved promise with no active Node handles.
process.exitCode = 1;
run().then(() => { process.exitCode = 0; }).catch(error => console.error(error));
