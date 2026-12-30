// Vérifie que la page du téléphone (parseSetting dans app.js) lit les réglages d'une étape importée comme le robot
// (Cookomix.setting) : mêmes cas, core/src/test/resources/reglages-importes.txt. Lancé par SettingParityTest (core),
// ou à la main : node tools/web-dev/test-reglages.js app/src/main/assets/web core/src/test/resources/reglages-importes.txt
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");

const web = process.argv[2] || path.join(__dirname, "../../app/src/main/assets/web");
const casesFile = process.argv[3] || path.join(__dirname, "../../core/src/test/resources/reglages-importes.txt");

const app = fs.readFileSync(path.join(web, "app.js"), "utf8");
const start = app.indexOf("// <lecture-reglage>"), end = app.indexOf("// </lecture-reglage>");
if (start < 0 || end < start) { console.log("app.js : balises <lecture-reglage> introuvables"); process.exit(1); }
// la normalisation est celle de la page (guide.js)
const norm = /const norm = (.*);\r?\n/.exec(fs.readFileSync(path.join(web, "guide.js"), "utf8"));
if (!norm) { console.log("guide.js : norm introuvable"); process.exit(1); }
const ctx = vm.createContext({});
vm.runInContext("const Guide = { norm: " + norm[1] + " };\n" + app.slice(start, end) + "\nthis.parseSetting = parseSetting;", ctx);

const describe = (m) => !m ? "aucun"
  : m.program === "turbo" ? "turbo " + m.pulses
  : m.program === "petrir" || m.program === "vapeur" ? m.program + " " + m.seconds
  : "manuel " + m.seconds + " v" + m.speed + " " + m.tempC + (m.reverse ? " inverse" : "");

const wrong = [];
let n = 0;
for (const line of fs.readFileSync(casesFile, "utf8").split(/\r?\n/)) {
  if (!line.trim() || line.startsWith("#")) continue;
  const [text, expected] = line.split("\t");
  n++;
  let got;
  try { got = describe(ctx.parseSetting(text)); } catch (e) { got = "exception " + e.message; }
  if (got !== expected) wrong.push(text + " : attendu « " + expected + " », lu « " + got + " »");
}
if (wrong.length) { console.log(wrong.join("\n")); process.exit(1); }
console.log(n + " cas : la page lit comme le robot");
