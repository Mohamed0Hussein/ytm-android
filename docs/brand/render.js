// Renders an HTML/SVG file to PNG with headless Chromium: node render.js in.html out.png width height
const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const [inp, out, w, h] = process.argv.slice(2);
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: +w, height: +h }, deviceScaleFactor: 1 });
  await p.goto('file://' + path.resolve(inp));
  await p.screenshot({ path: out, omitBackground: true });
  await b.close();
})();
