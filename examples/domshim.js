// Preloaded via `node --require domshim.js` so snabbdom's style module finds window/document.
const { JSDOM } = require("jsdom");
const dom = new JSDOM('<div id="app"></div>');
global.document = dom.window.document;
global.window = dom.window;
global.navigator = dom.window.navigator;
