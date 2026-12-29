#!/usr/bin/env node
/*
 * Robot simulé pour développer l'appli web de Toque sans le Monsieur Cuisine.
 * Sert app/src/main/assets/web et la même API que le serveur intégré au robot (docs/API-WEB.md),
 * avec une machine virtuelle : couvercle, balance, température, minuteries accélérables.
 *
 *   node tools/web-dev/robot-simule.js [fichier-recettes.json] [--port 8090]
 *
 * Puis ouvrir http://<adresse du PC>:8090 sur le téléphone (même Wi-Fi). Le code d'appairage
 * s'affiche dans ce terminal, comme il s'affichera sur l'écran du robot.
 */
"use strict";
const http = require("http");
const fs = require("fs");
const path = require("path");
const os = require("os");
const crypto = require("crypto");
const auto = require("./autonomie");

const args = process.argv.slice(2);
const portArg = args.indexOf("--port");
const PORT = portArg >= 0 ? Number(args[portArg + 1]) : 8090;
const DEF = path.join(__dirname, "..", "..", "..", "Toque-outils", "recettes");
const files = args.filter((a, i) => !a.startsWith("--") && args[i - 1] !== "--port");
const recipeFiles = files.length ? files : ["toque-recettes-perso.json", "toque-recettes-monde.json", "lidl-officielles.json", "lidl-smart.json", "lidl-classique.json", "lidl-plus.json"]
  .map((f) => path.join(DEF, f)).filter((f) => fs.existsSync(f));
const PHOTOS = fs.existsSync(path.join(DEF, "photos.json")) ? JSON.parse(fs.readFileSync(path.join(DEF, "photos.json"), "utf8")) : {};
const THUMBS = path.join(DEF, "..", "vignettes");   // photos préparées par tools/web-dev/vignettes.py
const WEB = path.join(__dirname, "..", "..", "app", "src", "main", "assets", "web");

// ------------------------------------------------------------------ recettes
// Corrige les petites erreurs d'import des recettes Monsieur Cuisine (sans rien changer à leurs réglages) :
// - étapes dont le texte est juste « Mode » / « Étape » : on écrit le réglage à la place, ou on les retire ;
// - fouet annoncé (« Installer le fouet », « avec le fouet ») mais lame réglée, à vitesse 4 ou moins : fouet ;
// - « pesée » de plus de 2,2 kg (une découpe hors du bol, lue comme un ajout) : la pesée est retirée, le texte reste ;
// - « batteur » (nom Lidl du fouet) posé : les réglages suivants à vitesse ≤ 4 sont au fouet, jusqu'à ce qu'il soit retiré ;
// - durées composées mal lues par l'import MC Plus (« 2 minutes 30 secondes/vitesse 4 » réglé 30 s) : durée entière ;
// - « programme Sens inverse/… » réglé en sens normal : sens inverse ;
// - étiquette de pesée coupée à 40 caractères (« Mettre 50 g de cacahuètes salées dans le ») : nom de l'ingrédient ;
// - quantité restée dans le nom de l'ingrédient (« 250 g de beurre mou », quantité vide) : quantité, unité et nom séparés.
const SANS_TEXTE = /^(mode|étape|etape)$/i;
const FOUET = /(installer|mettre|placer|insérer|monter|remettre)( en place)?( de nouveau)? (le )?(fouet|batteur)|avec le (fouet|batteur)|(fouet|batteur) en place/i;
const POSE_FOUET = /\b(ins[ée]rer|installer|mettre|placer|monter|remettre|équiper)\s+(en place\s+)?(de nouveau\s+)?(le |un |du )?(batteur|fouet)|(batteur|fouet) en place/i;
const DEPOSE_FOUET = /\b(retirer|enlever|ôter|sortir)\s+(le |du )?(batteur|fouet)|\b(rincer|nettoyer|vider|transvaser|transférer)\b/i;
const DUREE2 = /(\d+)\s*(heures?|minutes?)\s*(?:et\s*)?(\d+)\s*(minutes?|secondes?)\s*\//i;
const NOM_PESEE = /\d[\d\s]*\s*(?:g|ml|kg)\s+(?:de\s+|d['’]\s*)([^,.;:()]+?)(?=\s+(?:dans|à|au|aux|sur|en|par|et|puis|pour|avec)\b|[,.;:()]|$)/i;
const QTE_NOM = /^\s*(\d+(?:[ ,.\/]\d+)*|[½¼¾]|\d+\s*[½¼¾])[\s ]*(kg|g|ml|cl|l|c\.\s?[cs]\.|cuil\.? à (?:café|soupe)|cm|pincées?|sachets?|brins?|gousses?|tranches?|boîtes?|bottes?|feuilles?)?\.?[\s ]+(?:de\s+|d['’]\s*)?(.+)$/i;
function nettoyer(r) {
  for (const g of r.ingredients || []) g.items = (g.items || []).map((it0) => {
    let it = it0;
    if (!String(it.qty || "").trim()) {
      const q = QTE_NOM.exec(it.name || "");
      if (q) it = Object.assign({}, it, { qty: q[1].trim(), unit: q[2] || "", name: q[3].trim() });
    }
    // « 1 000 » -> 1000 ; « ½ », « 1 ½ », « 1 1/2 » -> 0.5, 1.5 : lisibles par la mise à l'échelle des portions et les courses
    const q0 = String(it.qty || "").trim();
    const qty = q0.replace(/(\d)[\s ](?=\d{3}\b)/g, "$1")
      .replace(/^(\d*)\s*([½¼¾])$/, (_, a, f) => String((+a || 0) + { "½": 0.5, "¼": 0.25, "¾": 0.75 }[f]))
      .replace(/^(\d+)\s+(\d)\/(\d)$/, (_, a, n, d) => String(+a + n / d));
    return qty === q0 ? it : Object.assign({}, it, { qty });
  });
  const steps = [];
  let fouet = false;   // batteur/fouet posé et pas encore retiré
  for (const s0 of r.steps || []) {
    const s = Object.assign({}, s0);
    // retours à la ligne et espaces multiples de l'import (« Appuyer touche Turbo \n2 secondes ») : un espace
    if (s.text) s.text = String(s.text).replace(/\s+/g, " ").trim();
    const tx = s.text || "";
    // « Appuyer 5 secondes sur la touche Turbo. » sans réglage : c'est un Turbo de 5 coups (comme les autres étapes Turbo de l'import)
    const turbo = !s.machine && /^appuyer (\d+) secondes? sur la touche turbo\.?$/i.exec(tx.trim());
    if (turbo && +turbo[1] >= 1 && +turbo[1] <= 10) s.machine = { program: "turbo", seconds: +turbo[1], speed: 0, tempC: 0, reverse: false, accessory: "blade", pulses: +turbo[1] };
    if (DEPOSE_FOUET.test(tx)) fouet = false;
    if (POSE_FOUET.test(tx)) fouet = true;
    if (s.machine && s.machine.program === "manuel") {
      const d = DUREE2.exec(tx);
      if (d) {
        const b = +d[3] * (/^m/i.test(d[4]) ? 60 : 1), a = +d[1] * (/^h/i.test(d[2]) ? 3600 : 60);
        if (s.machine.seconds === b) s.machine = Object.assign({}, s.machine, { seconds: a + b });
      }
      if (/programme Sens inverse\s*\//i.test(tx) && !s.machine.reverse) s.machine = Object.assign({}, s.machine, { reverse: true });
    }
    if (s.weigh) {
      let label = String(s.weigh.label || "").replace(/\s{2,}/g, " ").trim();
      // coupée par l'import : début du texte de l'étape, à 39-40 caractères
      const cut = label.length >= 35 && label.length < tx.replace(/\s{2,}/g, " ").trim().length && tx.replace(/\s{2,}/g, " ").startsWith(label);
      if (cut || label.length >= 40) { const n = NOM_PESEE.exec(tx); label = n ? n[1].trim().slice(0, 40) : ""; }
      s.weigh = Object.assign({}, s.weigh, { label });
    }
    if (SANS_TEXTE.test((s.text || "").trim())) {
      if (!s.machine && !s.weigh) continue;
      const m = s.machine;   // même résumé que l'import : « 2 min · 100 °C · vitesse 1 »
      s.text = m ? [m.seconds >= 60 ? Math.round(m.seconds / 60) + " min" : m.seconds + " s", m.tempC ? m.tempC + " °C" : "", m.program === "manuel" ? "vitesse " + m.speed : { petrir: "pétrir", vapeur: "vapeur", rissoler: "rissoler", turbo: "turbo" }[m.program]].filter(Boolean).join(" · ") : "Peser";
    }
    if (s.weigh && s.weigh.grams > 2200) delete s.weigh;
    const prev = steps[steps.length - 1];
    // même texte deux fois de suite, sans réglage ni pesée : doublon de la source, retiré
    const t = (s.text || "").trim();
    if (prev && t && t === (prev.text || "").trim()) {
      if (!s.machine && !s.weigh) continue;
      // pesée en double à l'identique : doublon de la source
      if (!s.machine && !prev.machine && s.weigh && prev.weigh && s.weigh.grams === prev.weigh.grams) continue;
      // texte nu puis le même texte avec réglage ou pesée : on garde la seconde, qui porte le réglage
      if (!prev.machine && !prev.weigh) { steps.pop(); }
      // pesée seule qui a hérité du texte de l'étape précédente (réglage) : elle dit juste ce qu'elle pèse
      else if (s.weigh && !s.machine && prev.machine) s.text = "Peser " + s.weigh.grams + " g";
      // sinon (même réglage répété : racler puis remixer, pétrir 2 × 2 min) : voulu, on garde
    }
    const ctx = (s.text || "") + " " + (prev ? prev.text || "" : "");
    if (s.machine && s.machine.program === "manuel" && s.machine.accessory !== "whisk" && s.machine.speed <= 4 && FOUET.test(ctx) && !/(retirer|enlever|ôter) (le )?(fouet|batteur)/i.test(s.text || ""))
      s.machine = Object.assign({}, s.machine, { accessory: "whisk" });
    if (s.machine) {
      // vitesse > 4, Turbo, pétrir… : forcément la lame (batteur retiré sans que le texte le dise)
      if (s.machine.program !== "manuel" || s.machine.speed > 4) fouet = false;
      else if (fouet && s.machine.accessory !== "whisk") s.machine = Object.assign({}, s.machine, { accessory: "whisk" });
    }
    steps.push(s);
  }
  // titre : « MONSIEUR CUISINE ÉDITON PLUS Confiture… » -> « Confiture… », espaces doublés
  const title = String(r.title || "").replace(/^\s*monsieur cuisine\s+[ée]dit?ion\s+(plus|smart|connect|trend)\s*/i, "").replace(/\s{2,}/g, " ").trim();
  for (const s of steps) if (s.text) s.text = s.text.replace(/[ \t]{2,}/g, " ").trim();
  return Object.assign(r, { title, steps });
}
const BY_ID_SEEN = new Set(), TITLE_SEEN = new Set();
const RECIPES = recipeFiles.flatMap((f) => {
  const raw = JSON.parse(fs.readFileSync(f, "utf8"));
  const all = Array.isArray(raw) ? raw : raw.recipes;
  // « *Rinçage » et consorts : programmes d'entretien ; recettes sans aucun réglage machine : pas pour le robot ;
  // réglages hors des limites du Connect (recettes d'autres modèles) : écartées
  // nettoyage (erreurs trouvées par Toque-outils/recettes/auditer_recettes.py), puis : une étape « Programme … non pris en charge »
  // (programme du MC Smart que le Connect n'a pas) ou un réglage sans durée = recette écartée
  // Écartées aussi (import MC Plus) : « Rinçage » (entretien) ; une étape SANS réglage qui cite un programme ou un réglage
  // (« faire cuire avec le programme Cuisson vapeur », « Sens inverse/10 secondes/vitesse 2 ») : le robot ne le ferait pas ;
  // une durée « temps indiqué sur le paquet + 5 minutes » : l'import n'a gardé que les 5 minutes.
  const list = all.map(nettoyer).filter((r) => !/^\*/.test(r.title) && !/^\s*(rin[cç]age|pr[ée]lavage|nettoyage|d[ée]tartrage)\b/i.test(r.title) && r.steps.some((s) => s.machine) && auto.safe(r)
      && !r.steps.some((s) => /non pris en charge/.test(s.text || "") || (s.machine && s.machine.program !== "turbo" && !(s.machine.seconds > 0))
        || (!s.machine && /programme (Saisir|Malaxer|Cuisson vapeur|Sens inverse)|\d+\s*(secondes?|seondes?|minutes?)\s*\/\s*(vitesse|\d+\s*°)|touche (Turbo|Cuisson)/i.test(s.text || ""))
        || (s.machine && (/paquet[^.]*\+\s*(\d+)\s*min/i.exec(s.text || "") || [])[1] * 60 === s.machine.seconds)))
    .map((r) => { if (!r.image && PHOTOS[r.id]) { const p = PHOTOS[r.id], src = p.source || "Wikimedia Commons"; r.image = p.url; r.imageCredit = [p.credit, p.licence, String(p.credit || "").includes(src) ? "" : src].filter(Boolean).join(" · "); } return r; })
    .filter((r) => !BY_ID_SEEN.has(r.id) && BY_ID_SEEN.add(r.id))
    // même plat publié pour plusieurs modèles (Connect, Smart, Plus…) : on garde la première version (fichiers dans l'ordre de préférence)
    .filter((r) => { const k = auto.norm(r.title).replace(/[^a-z0-9]+/g, " ").trim(); return !TITLE_SEEN.has(k) && TITLE_SEEN.add(k); })
    .map(auto.prepare);
  console.log(path.basename(f) + " : " + list.length + " recettes" + (all.length - list.length ? " (" + (all.length - list.length) + " écartées)" : ""));
  return list;
});
// Doublons : le même plat sous deux noms proches (« Sauce tomate » / « Sauce tomate maison », « Brioche » / « Brioches »).
// On garde la version Monsieur Cuisine d'origine (Lidl), puis celle qui a une photo, puis la première rencontrée.
// « sans », « fondant », « moelleux » restent dans la clé : ils changent le plat.
const DUP_STOP = new Set("de du des la le les au aux a et en d l un une sur pour ma mon mes son sa facile maison rapide express classique traditionnel traditionnelle recette minute mr monsieur cuisine connect facon fait home simple vite".split(" "));
const dupKey = (t) => auto.norm(t).replace(/\(.*?\)/g, " ").split(/[^a-z0-9]+/).filter((w) => w && !DUP_STOP.has(w)).map((w) => (w.length > 3 ? w.replace(/[sx]$/, "") : w)).sort().join(" ");
{
  const rank = (r) => (r.id.startsWith("web-") ? 0 : 10) + (r.image ? 0 : 1);
  const best = new Map();
  for (const r of RECIPES) { const k = dupKey(r.title), b = best.get(k); if (!b || rank(r) < rank(b)) best.set(k, r); }
  const before = RECIPES.length;
  for (let i = RECIPES.length - 1; i >= 0; i--) if (best.get(dupKey(RECIPES[i].title)) !== RECIPES[i]) RECIPES.splice(i, 1);
  // même recette sous un tout autre nom (« Sorbet à la menthe et à la pêche » / « Cocktail glacé à la pêche et à la menthe ») :
  // au moins 80 % des ingrédients identiques (nom + quantité) ET 80 % des réglages robot identiques. On garde le mieux classé, puis le premier.
  const ingSig = (r) => new Set((r.ingredients || []).flatMap((g) => g.items.map((i) => auto.norm(i.name).split(/[,(]/)[0].trim() + "|" + i.qty)));
  const macSig = (r) => r.steps.filter((s) => s.machine).map((s) => { const m = s.machine; return [m.program, m.seconds, m.speed, m.tempC, m.reverse].join(":"); });
  const sigs = RECIPES.map((r) => ({ r, ing: ingSig(r), mac: macSig(r) })), gone = new Set();
  for (let i = 0; i < sigs.length; i++) for (let j = i + 1; j < sigs.length; j++) {
    const a = sigs[i], b = sigs[j];
    if (gone.has(a.r) || gone.has(b.r) || a.ing.size < 3 || b.ing.size < 3 || Math.abs(a.mac.length - b.mac.length) > Math.max(a.mac.length, b.mac.length) * 0.2) continue;
    let c = 0; for (const x of a.ing) if (b.ing.has(x)) c++;
    if (c / (a.ing.size + b.ing.size - c) < 0.8) continue;
    const rest = b.mac.slice(); let k = 0;
    for (const x of a.mac) { const p = rest.indexOf(x); if (p >= 0) { k++; rest.splice(p, 1); } }
    if (k / Math.max(a.mac.length, b.mac.length, 1) >= 0.8) gone.add(rank(b.r) < rank(a.r) ? a.r : b.r);
  }
  for (let i = RECIPES.length - 1; i >= 0; i--) if (gone.has(RECIPES[i])) RECIPES.splice(i, 1);
  console.log("Doublons écartés : " + (before - RECIPES.length) + " (dont " + gone.size + " même recette sous un autre nom)");
}
const BY_ID = new Map(RECIPES.map((r) => [r.id, r]));
// valeurs nutritionnelles par portion (données Lidl, récupérées une fois dans nutrition.json)
const NUTRI = fs.existsSync(path.join(DEF, "nutrition.json")) ? JSON.parse(fs.readFileSync(path.join(DEF, "nutrition.json"), "utf8")) : {};
for (const r of RECIPES) if (NUTRI[r.id]) r.nutrition = NUTRI[r.id];

// ------------------------------------------------------------------ données de l'utilisateur (favoris, notes, historique)
// Gardées dans un fichier : elles survivent aux redémarrages (sur le robot : dans la base SQLite de Toque).
// TOQUE_DATA : dossier de données à part (instances de test), sans toucher aux vraies données
const DATA = process.env.TOQUE_DATA || path.join(DEF, "..");
const USER_FILE = path.join(DATA, "donnees-utilisateur.json");
const user = (() => { try { return JSON.parse(fs.readFileSync(USER_FILE, "utf8")); } catch (_) { return {}; } })();
user.notes = user.notes || {}; user.favorites = user.favorites || [];
const favorites = new Set(user.favorites);
let saveTimer = null;
function saveUser() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => { user.favorites = [...favorites]; fs.writeFile(USER_FILE, JSON.stringify(user, null, 1), () => {}); }, 300);
}
const noteOf = (id) => user.notes[id] || (user.notes[id] = { rating: 0, note: "", made: [] });
// réglages importés vérifiés, par recette (ReviewBook du robot) : { id: [empreintes] }, du plus ancien au plus récent ;
// 400 recettes, 80 réglages chacune au plus
user.verified = user.verified && typeof user.verified === "object" && !Array.isArray(user.verified) ? user.verified : {};
function recordVerified(id, title, prints, from) {
  const set = (user.verified[id] || []).filter((x) => !prints.includes(x)).concat(prints).slice(-80);
  delete user.verified[id]; user.verified[id] = set;
  const ids = Object.keys(user.verified); for (const k of ids.slice(0, Math.max(0, ids.length - 400))) delete user.verified[k];
  saveUser();
  const n = new Set(prints).size, x = n > 1 ? "s" : "";
  jlog("I", "vérification", "réglage" + x + " vérifié" + x + " : « " + String(title).slice(0, 80) + " » (" + id + "), " + n + " réglage" + x + ", depuis le " + from);
}
// réglages partagés (tous les téléphones), semaine + liste de courses partagée, recettes créées
user.settings = Object.assign({ ntfy: { on: false, topic: "bae-" + crypto.randomBytes(9).toString("hex") }, nutrition: { kcal: 2000, dinnerShare: 35, protein: 0 }, kid: false }, user.settings || {});
user.week = user.week || null;
user.recipes = user.recipes || [];
user.rev = user.rev || 1;
user.history = Array.isArray(user.history) ? user.history.slice(-300) : [];       // historique des cuissons
for (const e of user.history) if (!e.end) { e.end = e.start; e.outcome = "interrompue"; }   // redémarrage pendant une cuisson
user.reminders = Array.isArray(user.reminders) ? user.reminders.slice(0, 20) : [];  // rappels « Prêt pour »   // change à chaque modification partagée : les téléphones se mettent à jour
const bump = () => { user.rev++; saveUser(); pushState(null, true); };
user.recipes = user.recipes.filter((r) => {
  try { const p = auto.prepare(r); RECIPES.push(p); BY_ID.set(p.id, p); return true; }
  catch (e) { console.error("Recette perso illisible écartée :", String(r && r.id).slice(0, 40)); return false; }
});

// ------------------------------------------------------------------ alertes sur téléphone verrouillé (ntfy)
// Désactivé par défaut. Message court, sans donnée personnelle, envoyé au canal secret choisi par l'utilisateur.
// NTFY_URL permet de tester avec un faux serveur local (aucun envoi réel pendant le développement).
const NTFY = process.env.NTFY_URL || "https://ntfy.sh";
let lastAlert = "";
function ntfy(title, message, prio) {
  const n = user.settings.ntfy;
  if (!n.on || !/^[\w-]{8,64}$/.test(n.topic)) return;
  const u = new URL(NTFY.replace(/\/$/, "") + "/" + n.topic);
  const lib = u.protocol === "https:" ? require("https") : http;
  const req = lib.request(u, { method: "POST", headers: { Title: title.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[^\x20-\x7E]/g, "").slice(0, 120), Priority: String(prio || 4), Tags: "cook" } }, (r) => r.resume());
  req.on("error", () => {}); req.end(message);
}
let lastRecorded = null;   // une cuisson terminée n'est comptée qu'une fois

// ------------------------------------------------------------------ historique du robot
// une ligne par cuisson (recette ou mode manuel) : début, durée, température maximale, fin normale ou arrêt
let histCur = null;
function trackHistory(v) {
  const key = v ? v.recipeId + "@" + v.startedAt : null;
  if (histCur && histCur.key !== key) { finishHistory(histCur, "arrêtée"); histCur = null; }
  if (!v) return;
  if (!histCur) {
    histCur = { key, e: { id: v.recipeId, title: String(v.title || "").slice(0, 120), start: new Date(v.startedAt).toISOString(), end: null, maxC: 0, steps: v.steps || 1, outcome: "" } };
    user.history.push(histCur.e); if (user.history.length > 300) user.history.splice(0, user.history.length - 300);
  }
  histCur.e.maxC = Math.max(histCur.e.maxC, Math.round(machine.tempC));
  if (v.phase === "done" || v.phase === "stopped") { finishHistory(histCur, v.phase === "done" ? "terminée" : "arrêtée"); histCur.closed = true; }
}
function finishHistory(h, outcome) {
  if (h.closed) return;
  h.e.end = new Date().toISOString(); h.e.outcome = outcome; h.closed = true; saveUser();
}

// ------------------------------------------------------------------ rappels « Prêt pour XX:XX »
// gardés par le robot : l'alerte part sur le téléphone (ntfy) même écran verrouillé, appli fermée
const remSent = [];
function fireReminders() {
  const now = Date.now(); let changed = false;
  for (const r of user.reminders) if (!r.sent && r.at <= now) {
    r.sent = true; changed = true;
    // plafond de sortie : 30 alertes de rappel par heure au plus
    while (remSent.length && now - remSent[0] > 3600e3) remSent.shift();
    if (remSent.length < 30) { remSent.push(now); ntfy(r.title, r.text, 4); jlog("I", "rappel", r.title); }
  }
  const keep = user.reminders.filter((r) => !(r.sent && now - r.at > 6 * 3600e3));
  if (keep.length !== user.reminders.length) { user.reminders = keep; changed = true; }
  if (changed) bump();
}

// ------------------------------------------------------------------ appairage
let PAIR_CODE = String(crypto.randomInt(0, 1000000)).padStart(6, "0");   // change après 20 échecs (force brute)
// jeton → appareil { id, name, createdAt, lastUsedAt } (Pairing.kt) ; un jeton inutilisé 180 jours ne vaut plus rien
const tokens = new Map();
const EXPIRE_DAYS = 180;

// ------------------------------------------------------------------ machine virtuelle
const machine = { lidOpens: 0, lidOpen: false, bowl: true, weightG: 0, tempC: 22, speed: 0, reverse: false, targetC: 0 };
let speedup = 10;      // le temps de cuisson passe 10 fois plus vite par défaut
let run = null;        // cuisson en cours (voir autonomie.js)

// Réglage manuel demandé par le téléphone → réglage machine validé (types et bornes ; les règles croisées sont dans auto.safe)
const TEMPS_OK = [0, 37, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130];
function manualSetting(b) {
  // nombre ou chaîne numérique seulement (comme Setting.speed: Int sur le robot) : pas de [5], true, null
  const int = (v) => (typeof v === "number" || (typeof v === "string" && v.trim() !== "")) ? Math.round(Number(v)) : NaN;
  const program = String(b.program || "");
  const base = { seconds: int(b.seconds), speed: 0, tempC: 0, reverse: false, accessory: "blade", pulses: 0 };
  if (program === "turbo") {
    const n = int(b.pulses);
    if (!(n >= 1 && n <= 10)) return "Turbo : de 1 à 10 impulsions.";
    if (b.accessory === "whisk") return "Pas de Turbo avec le fouet.";   // Safety.kt accessory_turbo
    return Object.assign(base, { program, seconds: n, speed: 10, pulses: n });   // 1 impulsion ≈ 1 s
  }
  if (!(base.seconds >= 1)) return "Durée manquante.";
  if (program === "petrir" || program === "vapeur" || program === "rissoler") return Object.assign(base, { program });
  if (program !== "manuel") return "Programme inconnu.";
  const speed = int(b.speed), tempC = int(b.tempC || 0);
  if (!(speed >= 1 && speed <= 10)) return "Vitesse de 1 à 10.";
  if (!TEMPS_OK.includes(tempC)) return "Température non proposée par le robot.";
  return Object.assign(base, { program, speed, tempC, reverse: !!b.reverse, accessory: b.accessory === "whisk" ? "whisk" : "blade" });
}

function machineState() {
  const ready = machine.bowl && !run;
  return {
    link: "ok", ready, lidOpen: machine.lidOpen, bowl: machine.bowl, weightG: Math.round(machine.weightG),
    tempC: Math.round(machine.tempC), speed: machine.speed, reverse: machine.reverse, tareG: Math.round(machine.tareG || 0),
    message: !machine.bowl ? "Bol absent" : run ? "Cuisson en cours" : "",
  };
}

// ------------------------------------------------------------------ JOURNAL (même format que Logbook.kt sur le robot)
// « 2026-11-22 14:03:12.123 A [tag] message » : I = info, A = attention, E = erreur. Fichier à côté des données
// utilisateur ; purge automatique des entrées plus vieilles que la durée choisie (1 à 90 jours, 7 par défaut)
// et plafond de 5 000 entrées : le journal ne sature jamais le robot.
const JOURNAL_FILE = path.join(DATA, "journal-robot.log");
const J_MAX = 5000, J_LINE = /^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) ([IAE]) \[([^\]]*)\] (.*)$/;
const journal = [];
const jDays = () => Math.max(1, Math.min(90, Math.round(Number((user.journal || {}).days)) || 7));
const pad = (n, k) => String(n).padStart(k || 2, "0");
const jStamp = (d) => d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()) + " " + pad(d.getHours()) + ":" + pad(d.getMinutes()) + ":" + pad(d.getSeconds()) + "." + pad(d.getMilliseconds(), 3);
const jLine = (e) => e.time + " " + e.level + " [" + e.tag + "] " + e.msg.replace(/\r?\n/g, "\n\t");
function jlog(level, tag, msg) {
  const d = new Date(), e = { t: d.getTime(), time: jStamp(d), level, tag: String(tag).slice(0, 24), msg: String(msg).slice(0, 4000) };
  journal.push(e);
  if (journal.length > J_MAX) journal.splice(0, journal.length - J_MAX);
  fs.appendFile(JOURNAL_FILE, jLine(e) + "\n", () => {});
  return e;
}
function jPurge() {
  const cut = Date.now() - jDays() * 86400000;
  let drop = 0;
  while (drop < journal.length && journal[drop].t < cut) drop++;
  if (journal.length - drop > J_MAX) drop = journal.length - J_MAX;
  if (drop) journal.splice(0, drop);
  fs.writeFile(JOURNAL_FILE, journal.map((e) => jLine(e) + "\n").join(""), () => {});
}
(() => {   // relecture au démarrage
  let text = ""; try { text = fs.readFileSync(JOURNAL_FILE, "utf8"); } catch (_) { return; }
  for (const l of text.split("\n")) {
    if (l.startsWith("\t") && journal.length) { journal[journal.length - 1].msg += "\n" + l.slice(1); continue; }
    const m = J_LINE.exec(l); if (!m) continue;
    const t = Date.parse(m[1].replace(" ", "T"));
    journal.push({ t: isNaN(t) ? Date.now() : t, time: m[1], level: m[2], tag: m[3], msg: m[4] });
  }
  jPurge();
})();
setInterval(jPurge, 30 * 60000);
// une même alerte au plus une fois par minute
const jSeen = new Map();
function jalert(key, level, tag, msg) { const now = Date.now(); if (now - (jSeen.get(key) || 0) < 60000) return; jSeen.set(key, now); jlog(level, tag, msg); }
const since = new Map();
function lasting(key, cond, ms) { if (!cond) { since.delete(key); return false; } if (!since.has(key)) since.set(key, Date.now()); return Date.now() - since.get(key) >= ms; }
// ce que chaque commande du téléphone a demandé, en clair (jamais le code d'appairage)
function describe(p, b) {
  const m = b || {};
  switch (p) {
    case "/api/cook": return "lancer « " + ((BY_ID.get(m.id) || {}).title || m.id) + " »" + (m.scale && m.scale !== 1 ? " ×" + m.scale : "") + (m.hotBlendOk ? " (mixage chaud accepté)" : "") + (m.reviewOk === true ? " (réglages importés vérifiés)" : "");
    case "/api/control": return "commande « " + m.action + " »" + (m.step !== undefined ? " (étape " + (Number(m.step) + 1) + ")" : "");
    case "/api/manual": return "mode manuel « " + String(m.label || "réglage libre").slice(0, 60) + " » : " + [m.program, m.seconds ? m.seconds + " s" : m.pulses ? m.pulses + " coups" : "", m.speed ? "vitesse " + m.speed : "", m.tempC ? m.tempC + " °C" : "", m.reverse ? "sens inverse" : "", m.accessory === "whisk" ? "fouet" : ""].filter(Boolean).join(", ");
    case "/api/tare": return "balance remise à zéro";
    case "/api/sleep": return "mise en veille de l'écran du robot";
    case "/api/warm": return "maintien au chaud 60 °C pendant " + (Number(m.minutes) || 0) + " min";
    case "/api/reminders": return "rappel programmé : " + (Array.isArray(m.reminders) ? m.reminders.map((x) => String((x && x.title) || "").slice(0, 60)).join(" ; ") : String(m.title || "").slice(0, 60));
    case "/api/reminders/delete": return "rappel supprimé";
    case "/api/favorite": return (m.on === false ? "retirer des favoris : " : "favori : ") + ((BY_ID.get(m.id) || {}).title || m.id);
    case "/api/settings": return "réglages modifiés : " + Object.keys(m).join(", ");
    case "/api/week": return "semaine enregistrée";
    case "/api/notes": return "note sur « " + ((BY_ID.get(m.id) || {}).title || m.id) + " »";
    case "/api/recipes": return "recette enregistrée : « " + String(m.title || "").slice(0, 60) + " »";
    case "/api/recipes/delete": return "recette supprimée : " + m.id;
    case "/api/reviews/forget": return m.all === true ? "toutes les vérifications de réglages oubliées" : "réglages à revérifier : « " + ((BY_ID.get(m.id) || {}).title || m.id) + " »";
    case "/api/ntfy-test": return "test d'alerte téléphone";
    case "/api/sim": return "simulateur : " + m.action + (m.grams ? " " + m.grams + " g" : "") + (m.x ? " ×" + m.x : "");
    default: return p;
  }
}

const engine = auto.createEngine({
  machine,
  // le vrai robot passe ici par MachineController (sécurités de Safety.kt) ; le simulateur applique juste le réglage
  setMotor(setting) {
    machine.speed = setting ? setting.speed : 0;
    machine.reverse = setting ? !!setting.reverse : false;
    machine.targetC = setting ? setting.tempC || 0 : 0;
  },
  beep(kind) { process.stdout.write(kind === "alert" ? "\x07[robot] bip bip bip\n" : "[robot] bip\n"); },
});

// ------------------------------------------------------------------ suivi pour le journal
let jPrev = { key: "", phase: "", step: -1, lid: machine.lidOpen, bowl: machine.bowl };
function watch() {
  const v = engine.view();
  const key = v ? v.recipeId + "@" + v.startedAt : "";
  if (key !== jPrev.key) {
    if (jPrev.key && jPrev.phase !== "done") jlog("I", "programme", "arrêté avant la fin : « " + jPrev.title + " » (étape " + (jPrev.step + 1) + ")");
    if (v) jlog("I", "programme", "démarré : « " + v.title + " » (" + v.steps + " étape" + (v.steps > 1 ? "s" : "") + ")");
    jPrev = Object.assign(jPrev, { key, phase: "", step: -1, title: v ? v.title : "" });
  }
  if (v) {
    if (v.step !== jPrev.step && v.phase !== "done" && v.text) jlog("I", "programme", "étape " + (v.step + 1) + "/" + v.steps + " : " + String(v.text).slice(0, 140));
    if (v.phase !== jPrev.phase) {
      const what = { add: "arrêt : ajout d'ingrédients", hand: "arrêt : geste à faire", done: "terminé : « " + v.title + " »", paused: "en pause", countdown: "reprise dans quelques secondes", cooking: "le robot travaille" }[v.phase] || "phase « " + v.phase + " »";
      jlog(v.phase === "paused" ? "A" : "I", "programme", what);
    }
    jPrev.step = v.step; jPrev.phase = v.phase;
  }
  if (machine.lidOpen !== jPrev.lid) { jlog("I", "capteurs", machine.lidOpen ? "couvercle ouvert" : "couvercle fermé"); jPrev.lid = machine.lidOpen; }
  if (machine.bowl !== jPrev.bowl) { jlog("I", "capteurs", machine.bowl ? "bol en place" : "bol retiré"); jPrev.bowl = machine.bowl; }
  // incohérences (mêmes règles que SnapshotWatcher sur le robot)
  if (machine.speed > 0 && machine.lidOpen) jalert("lid-motor", "E", "incohérence", "moteur en marche couvercle ouvert (vitesse " + machine.speed + ")");
  if (lasting("motor-idle", machine.speed > 0 && !run, 3000)) jalert("motor-idle", "E", "incohérence", "moteur en marche sans programme depuis plus de 3 s");
  if (lasting("heat-idle", machine.targetC > 0 && !run, 3000)) jalert("heat-idle", "E", "incohérence", "chauffe demandée sans programme depuis plus de 3 s");
  if (machine.tempC > 140) jalert("overheat", "E", "incohérence", "température " + Math.round(machine.tempC) + " °C (au-delà de 140 °C)");
  if (run && machine.weightG - (machine.tareG || 0) > 2500) jalert("weight", "A", "incohérence", "poids mesuré " + Math.round(machine.weightG) + " g pendant un programme (bol 2,2 kg max)");
}

// ------------------------------------------------------------------ diffusion en direct (SSE)
const listeners = new Set();
let lastSent = "";
function pushState(only, force) {
  const view = engine.view();
  // alerte une seule fois par arrêt : « À toi », « C'est prêt »
  if (view && ["add", "hand", "done"].includes(view.phase)) {
    const k = view.recipeId + view.startedAt + view.phase + view.step;
    if (k !== lastAlert) { lastAlert = k; ntfy(view.phase === "done" ? "C'est prêt : " + view.title : "À toi : " + view.title, view.phase === "done" ? "Le robot a terminé." : view.text, view.phase === "done" ? 4 : 5); }
  }
  // le simulateur tient lieu de robot qui demande la vérification des réglages importés (un Connect ne la demande pas)
  const body = JSON.stringify({ machine: machineState(), run: view, rev: user.rev, reviewImported: true });
  if (!force && body === lastSent) return;
  if (!only) lastSent = body;
  for (const res of only ? [only] : listeners) res.write("data: " + body + "\n\n");
}
setInterval(() => { for (const res of listeners) res.write(": ping\n\n"); }, 15000);

let last = Date.now();
setInterval(() => {
  const now = Date.now(), dt = now - last; last = now;
  const simDt = dt * speedup;
  // température : monte vers la consigne, redescend doucement sans chauffe
  if (machine.targetC > 0) machine.tempC += Math.sign(machine.targetC - machine.tempC) * Math.min(Math.abs(machine.targetC - machine.tempC), 0.004 * simDt);
  else machine.tempC = Math.max(22, machine.tempC - 0.0006 * simDt);
  run = engine.tick(dt, simDt);
  watch();
  // historique : une recette menée jusqu'au bout est notée « faite » (pas le mode manuel)
  const v = engine.view();
  trackHistory(v);
  fireReminders();
  if (v && v.phase === "done" && v.recipeId !== "manuel") {
    const key = v.recipeId + "@" + v.startedAt;
    if (lastRecorded !== key) { lastRecorded = key; noteOf(v.recipeId).made.push(new Date().toISOString()); saveUser(); }
  }
  pushState();
}, 200);

// ------------------------------------------------------------------ HTTP
const TYPES = { ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml", ".png": "image/png", ".webp": "image/webp", ".woff2": "font/woff2", ".webmanifest": "application/manifest+json", ".json": "application/json" };

const zlib = require("zlib");
let recipesCache = null;   // réponse de GET /api/recipes ; remise à null quand une recette ou un favori change
function send(res, status, obj) {
  if (obj && obj.error) res._err = obj.error;
  const body = JSON.stringify(obj);
  const headers = { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" };
  // grosses réponses (liste de recettes) compressées : ~6 fois moins à transférer
  if (body.length > 20000 && /\bgzip\b/.test(res.req.headers["accept-encoding"] || "")) {
    res.writeHead(status, Object.assign(headers, { "Content-Encoding": "gzip", "Vary": "Accept-Encoding" }));
    return res.end(zlib.gzipSync(body, { level: 6 }));
  }
  res.writeHead(status, headers);
  res.end(body);
}
function readBody(req) {
  return new Promise((resolve) => {
    let data = "";
    req.on("data", (c) => { data += c; if (data.length > 1e5) req.destroy(); });
    req.on("end", () => { try { resolve(data ? JSON.parse(data) : {}); } catch (_) { resolve({}); } });
  });
}
function tokenOf(req) {
  const m = /^Bearer (.+)$/.exec(req.headers.authorization || "");
  return m ? m[1] : null;
}
// appareil retiré ou expiré : ses flux en direct se ferment (EventHub.closeDevice)
function forgetToken(t) {
  const d = tokens.get(t); if (!d) return;
  tokens.delete(t);
  for (const l of [...listeners]) if (l.device === d.id) { listeners.delete(l); l.end(); }
}
function knownToken(t) {
  const d = t && tokens.get(t);
  if (!d) return false;
  if (Date.now() - d.lastUsedAt > EXPIRE_DAYS * 86400e3) { forgetToken(t); return false; }
  d.lastUsedAt = Date.now();
  return true;
}
function authed(req) { return knownToken(tokenOf(req)); }

// ------------------------------------------------------------------ protections
// En-têtes de sécurité. style-src garde 'unsafe-inline' : les schémas SVG animés portent des attributs style
// (variables d'animation) ; aucun script en ligne n'est autorisé, c'est ce qui protège des injections.
const SEC_HEADERS = {
  "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer", "X-Frame-Options": "DENY",
  "Content-Security-Policy": "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' https: data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
};
// limites de débit par appareil (adresse IP) : pages et images, commandes, et essais de code d'appairage
const buckets = new Map();
function limited(key, max, windowMs) {
  const now = Date.now(), b = buckets.get(key);
  if (!b || now > b.reset) { buckets.set(key, { n: 1, reset: now + windowMs }); return false; }
  return ++b.n > max;
}
setInterval(() => { const now = Date.now(); for (const [k, b] of buckets) if (now > b.reset) buckets.delete(k); }, 60000);
let pairFails = 0, pairFailsReset = 0;   // garde-fou global contre un balayage des 10 000 codes

// ------------------------------------------------------------------ mise à jour envoyée depuis le PC (simulée)
// Mêmes contrôles que le robot (ApkUploadRoute.kt, core/.../update/ApkUpload.kt) : appareil appairé, type APK, longueur
// obligatoire, 64 Mo au plus, un seul envoi à la fois (le second est refusé), oubli au bout de 5 min. Rien n'est installé :
// le corps est lu (SHA-256) puis jeté ; la « vérification » demande une archive ZIP (« PK ») ; l'écran du robot se
// simule par POST /api/sim {action:"update", answer:"install"|"refuse"}.
const UPD_TYPE = "application/vnd.android.package-archive", UPD_MAX = 64 * 1024 * 1024, UPD_EXPIRY = 5 * 60000;
let simVersion = "dev", simCode = 1;
let upd = { state: "idle" };
function updDevice(ua) { ua = String(ua || ""); return /iPhone/.test(ua) ? "iPhone" : /iPad/.test(ua) ? "iPad" : /Android/.test(ua) ? "Android" : /Windows|Macintosh|Linux|CrOS/.test(ua) ? "Ordinateur" : "Appareil inconnu"; }
function updView() {
  if (upd.state === "waiting" && Date.now() > upd.expiresAt) upd = { state: "expired", device: upd.device, reason: "Pas de confirmation sur le robot en 5 min : envoi oublié." };
  const v = Object.assign({}, upd); delete v.expiresAt;
  if (upd.state === "waiting") v.expiresInMs = Math.max(0, upd.expiresAt - Date.now());
  return v;
}
function receiveUpdate(req, res, ip) {
  // comme le robot : connexion fermée après chaque envoi (un refus arrive avant la fin du corps, jamais réutilisable)
  res.setHeader("Connection", "close");
  const refuse = (status, error) => { req.resume(); send(res, status, { error }); jlog("A", "maj", "mise à jour refusée : " + error); };
  if (!authed(req)) { jalert("401:" + ip, "A", "sécurité", "mise à jour refusée : appareil non appairé (" + ip + ")"); req.resume(); return send(res, 401, { error: "Appaire d'abord cet appareil avec le code affiché sur le robot." }); }
  if (String(req.headers["content-type"] || "").split(";")[0].trim().toLowerCase() !== UPD_TYPE) return refuse(415, "Envoie le fichier .apk tel quel (type " + UPD_TYPE + ").");
  const lenH = req.headers["content-length"];
  if (lenH === undefined) return refuse(411, "Taille du fichier inconnue : envoi refusé.");
  if (!/^\d{1,11}$/.test(lenH) || Number(lenH) === 0) return refuse(400, "Taille du fichier invalide.");
  const len = Number(lenH);
  if (len > UPD_MAX) return refuse(413, "Fichier trop gros (64 Mo au maximum).");
  updView();
  if (["receiving", "waiting", "installing"].includes(upd.state)) return refuse(409, "Une mise à jour est déjà en cours d'envoi ou attend sur l'écran du robot.");
  const device = updDevice(req.headers["user-agent"]);
  const mine = upd = { state: "receiving", device };
  const hash = crypto.createHash("sha256");
  let got = 0, magic = "", finished = false;
  const timer = setTimeout(() => req.destroy(), 30000 + len * 1000 / (256 * 1024));   // délai total proportionnel à la taille
  req.on("data", (c) => { got += c.length; if (magic.length < 2) magic += c.toString("latin1", 0, 2 - magic.length); hash.update(c); if (got > len) req.destroy(); });
  req.on("end", () => {
    finished = true; clearTimeout(timer);
    if (upd !== mine) return;
    if (got !== len) { upd = { state: "idle" }; return send(res, 400, { error: "Envoi incomplet : réessaie." }); }
    const sha256 = hash.digest("hex");
    if (magic !== "PK") {
      upd = { state: "refused", device, reason: "Ce fichier n'est pas un APK lisible." };
      jlog("A", "maj", "mise à jour refusée : " + upd.reason);
      return send(res, 422, Object.assign(updView(), { error: upd.reason }));
    }
    // sur le robot : paquet app.toque, même certificat, versionCode plus grand (PackageManager) ; ici, version suivante
    upd = { state: "waiting", id: crypto.randomBytes(8).toString("hex"), version: simVersion + "+1", versionCode: simCode + 1, installed: simVersion, installedCode: simCode,
      size: len, sha256, device, expiresAt: Date.now() + UPD_EXPIRY };
    jlog("I", "maj", "mise à jour reçue de " + device + " : version " + upd.version + ", " + Math.round(len / 1024) + " Ko, SHA-256 " + sha256.slice(0, 16) + "… ; en attente de confirmation");
    console.log("[robot] mise à jour reçue (" + Math.round(len / 1024) + " Ko) : écran du robot simulé par POST /api/sim {\"action\":\"update\",\"answer\":\"install\"|\"refuse\"}");
    send(res, 202, updView());
  });
  req.on("close", () => { clearTimeout(timer); if (!finished && upd === mine) upd = { state: "idle" }; });
}
// nouveautés simulées (sur le robot : date de première vue notée par la synchro de nuit), voir /api/sim { action: "news" }
const simNews = new Map();

async function handle(req, res) {
  for (const k in SEC_HEADERS) res.setHeader(k, SEC_HEADERS[k]);
  // anti « DNS rebinding » : seul un accès par adresse IP, localhost ou nom .local est accepté
  const host = String(req.headers.host || "").replace(/:\d+$/, "").replace(/^\[|\]$/g, "");
  if (!/^(localhost|127\.0\.0\.1|::1|\d{1,3}(\.\d{1,3}){3}|[a-z0-9-]+\.local)$/i.test(host)) { res.writeHead(421, { "Content-Type": "text/plain; charset=utf-8" }); return res.end("Hôte non autorisé"); }
  const ip = req.socket.remoteAddress || "?";
  const url = new URL(req.url, "http://robot");
  const p = url.pathname;
  if (!p.startsWith("/api/")) return serveStatic(p, res);
  if (limited("all:" + ip, 900, 60000)) return send(res, 429, { error: "Trop de requêtes : réessaie dans une minute." });
  if (req.method === "POST" && p !== "/api/sim" && limited("post:" + ip, 90, 60000)) return send(res, 429, { error: "Trop de commandes : réessaie dans une minute." });

  // corps (APK, jusqu'à 64 Mo) lu en flux par sa propre route, jamais par readBody (100 Ko)
  if (req.method === "POST" && p === "/api/update") return receiveUpdate(req, res, ip);
  if (req.method === "GET" && p === "/api/info")
    return send(res, 200, { name: "Toque", robot: "Monsieur Cuisine Connect (simulé)", version: simVersion, recipes: RECIPES.length, simulator: true, speedup });
  if (req.method === "GET" && p === "/api/recipes") {
    // ~2000 résumés : sérialisés et compressés une fois (sinon ~95 ms de boucle bloquée à chaque appel, sans jeton)
    if (!recipesCache) { const json = JSON.stringify({ recipes: RECIPES.map((r) => auto.summary(r, favorites.has(r.id))) }); recipesCache = { json, gz: zlib.gzipSync(json, { level: 9 }) }; }
    const gz = /\bgzip\b/.test(req.headers["accept-encoding"] || "");
    res.writeHead(200, Object.assign({ "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", "Vary": "Accept-Encoding" }, gz ? { "Content-Encoding": "gzip" } : {}));
    return res.end(gz ? recipesCache.gz : recipesCache.json);
  }
  if (req.method === "GET" && p.startsWith("/api/recipes/")) {
    const r = BY_ID.get(dec(p.slice("/api/recipes/".length)));
    return r ? send(res, 200, auto.detail(r, favorites.has(r.id))) : send(res, 404, { error: "Recette introuvable" });
  }
  if (req.method === "GET" && p.startsWith("/api/image/")) {
    // sur le robot : photo stockée localement ; ici : redirection vers la photo publiée
    const id = dec(p.slice("/api/image/".length));
    const size = url.searchParams.get("s") === "l" ? "l" : "s";
    const local = path.join(THUMBS, id.replace(/[^\w.-]/g, "_") + "-" + size + ".webp");
    if (fs.existsSync(local)) {
      res.writeHead(200, { "Content-Type": "image/webp", "Cache-Control": "public, max-age=86400" });
      return fs.createReadStream(local).pipe(res);
    }
    const r = BY_ID.get(id);
    if (r && /^https?:\/\//.test(r.image)) { res.writeHead(302, { Location: r.image, "Cache-Control": "max-age=86400" }); return res.end(); }
    res.writeHead(404); return res.end();
  }
  if (req.method === "GET" && p === "/api/events") {
    // flux en direct : l'état est poussé dès qu'il change (pas d'attente de la prochaine interrogation)
    // Refus AVANT le 200 : l'appli voit une vraie erreur et reste en interrogation au lieu d'osciller.
    // Jeton en paramètre (?t=…) : EventSource n'envoie pas d'en-tête. Comme EventHub.reserve : 2 flux par appareil,
    // au-delà son flux le plus ancien (30 s au moins) est fermé ; 4 en tout, au-delà un appairé prend la place d'un
    // non appairé (même récent), sinon d'un flux ancien ; un non appairé ne ferme qu'un flux non appairé ancien.
    // Le flux garde l'appareil : le retirer le ferme.
    const tk = tokenOf(req) || url.searchParams.get("t");
    const paired = knownToken(tk);
    const device = paired ? tokens.get(tk).id : null;
    const now = Date.now(), old = (l) => now - l.at >= 30000, evicted = [];
    const all = [...listeners];
    if (all.filter((l) => l.ip === ip).length >= 2) {
      const e = all.find((l) => l.ip === ip && old(l));
      if (!e) return send(res, 503, { error: "Trop de flux en direct." });
      evicted.push(e);
    }
    if (all.length - evicted.length >= 4) {
      const free = (l) => !evicted.includes(l) && !l.paired;
      const e = paired ? all.find(free) || all.find((l) => !evicted.includes(l) && old(l)) : all.find((l) => free(l) && old(l));
      if (!e) return send(res, 503, { error: "Trop de flux en direct." });
      evicted.push(e);
    }
    for (const e of evicted) { listeners.delete(e); e.end(); }
    res.writeHead(200, { "Content-Type": "text/event-stream", "Cache-Control": "no-store", "Connection": "keep-alive", "X-Accel-Buffering": "no" });
    res.write("retry: 3000\n\n");
    res.ip = ip; res.paired = paired; res.device = device; res.at = now; listeners.add(res); pushState(res, true);
    req.on("close", () => listeners.delete(res));
    return;
  }
  // le canal ntfy n'est montré qu'aux téléphones appairés
  if (req.method === "GET" && p === "/api/settings")
    return send(res, 200, { settings: authed(req) ? user.settings : Object.assign({}, user.settings, { ntfy: { on: user.settings.ntfy.on, topic: "" }, diet: undefined, exclude: undefined, fridge: undefined, nutrition: undefined }), rev: user.rev });
  if (req.method === "GET" && p === "/api/week") return send(res, 200, { week: user.week, rev: user.rev });
  // nouveautés Lidl (Novelties du robot) : 30 jours, les plus récentes d'abord, encore au catalogue ; publiques, sans profil
  if (req.method === "GET" && p === "/api/news") {
    const now = Date.now();
    const news = [...simNews].filter(([id, t]) => BY_ID.has(id) && t <= now + 86400e3 && now - t < 30 * 86400e3)
      .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, 300).map(([id, seen]) => ({ id, seen }));
    return send(res, 200, { news, days: 30, max: 12 });
  }
  if (req.method === "GET" && p === "/api/state")
    return send(res, 200, { machine: machineState(), run: engine.view(), rev: user.rev, reviewImported: true });

  // pas de requête « simple » cross-site (text/plain sans pré-vol CORS) : JSON obligatoire
  if (req.method === "POST" && !/^application\/json\b/i.test(req.headers["content-type"] || "")) return send(res, 415, { error: "JSON attendu." });
  const body = req.method === "POST" ? await readBody(req) : {};
  if (req.method === "POST") res.on("finish", () => pushState());
  if (req.method === "POST" && !p.startsWith("/api/logs")) res.on("finish", () => {
    if (p === "/api/pair") return jlog(res.statusCode === 200 ? "I" : "A", "appairage", res.statusCode === 200 ? "téléphone appairé : " + String(body.device || "inconnu").slice(0, 60) : "essai refusé depuis " + ip + " : " + (res._err || res.statusCode));
    if (res.statusCode === 401) return jalert("401:" + ip, "A", "sécurité", "commande refusée : appareil non appairé (" + ip + ")");
    const lvl = res.statusCode >= 500 ? "E" : res.statusCode >= 400 ? "A" : "I";
    jlog(lvl, lvl === "I" ? "commande" : "refus", describe(p, body) + (res.statusCode >= 400 ? " → " + (res._err || "erreur " + res.statusCode) : ""));
  });
  if (req.method === "POST" && p === "/api/pair") {
    // 5 essais ratés par appareil toutes les 10 minutes, 20 au total : deviner le code (10 000 possibilités) devient impossible
    if (Date.now() > pairFailsReset) { pairFails = 0; pairFailsReset = Date.now() + 600000; }
    if (pairFails >= 10 || (buckets.get("pair:" + ip) || {}).n >= 5) return send(res, 429, { error: "Trop d'essais : attends 10 minutes, ou redémarre le robot pour un nouveau code." });
    const ok = /^\d{6}$/.test(String(body.code || "")) && crypto.timingSafeEqual(Buffer.from(String(body.code).padEnd(6).slice(0, 6)), Buffer.from(PAIR_CODE));
    if (!ok) {
      limited("pair:" + ip, 5, 600000);
      // salve de 20 échecs : nouveau code (sur le robot : affiché à l'écran), la force brute ne converge plus
      if (++pairFails >= 10) { PAIR_CODE = String(crypto.randomInt(0, 1000000)).padStart(6, "0"); console.log("Trop d'essais d'appairage : nouveau code : " + PAIR_CODE); }
      return send(res, 403, { error: "Code incorrect : regarde l'écran du robot." }); }
    const t = crypto.randomBytes(24).toString("hex");
    tokens.set(t, { id: crypto.createHash("sha256").update(t).digest("hex").slice(0, 12), name: updDevice(body.device), createdAt: Date.now(), lastUsedAt: Date.now() });
    console.log("[robot] téléphone appairé : " + (body.device || "inconnu"));
    return send(res, 200, { token: t });
  }
  if (req.method === "POST" && p === "/api/sim") {
    if (body.action === "open") { if (!machine.lidOpen) machine.lidOpens++; machine.lidOpen = true; }
    else if (body.action === "close") machine.lidOpen = false;
    else if (body.action === "pour" || body.action === "pourAll") {
      if (!machine.lidOpen) return send(res, 409, { error: "Ouvre d'abord le couvercle." });
      const v = engine.view();
      const want = v && v.add ? Math.max(0, v.add.grams - (machine.weightG - v.add.startWeight)) : 200;
      machine.weightG += body.action === "pour" ? Number(body.grams) || 100 : want;
    } else if (body.action === "speed") speedup = Math.max(1, Math.min(120, Number(body.x) || 1));
    else if (body.action === "update") {   // l'écran du robot : « Installer » ou « Refuser » (jamais sur le vrai robot)
      updView();
      if (upd.state !== "waiting") return send(res, 409, { error: "Aucune mise à jour n'attend." });
      if (body.answer === "refuse") { upd = { state: "refused", device: upd.device, reason: "Refusé sur l'écran du robot." }; return send(res, 200, { ok: true }); }
      const mine = upd; upd = Object.assign({}, upd, { state: "installing" });
      jlog("I", "maj", "mise à jour " + mine.version + " acceptée sur l'écran du robot (simulée)");
      setTimeout(() => { simVersion = mine.version; simCode = mine.versionCode; upd = { state: "idle" }; }, 2000);   // « redémarrage » de Bae
    } else if (body.action === "news") {   // la synchro de nuit du robot : recette « arrivée » il y a N jours (Nouveautés)
      if (!BY_ID.has(body.id)) return send(res, 404, { error: "Recette introuvable" });
      simNews.set(String(body.id), Date.now() - Math.max(0, Math.min(400, Number(body.days) || 0)) * 86400e3);
    }
    return send(res, 200, { ok: true });
  }

  // tout ce qui suit pilote le robot : téléphone appairé obligatoire
  if (!authed(req)) return send(res, 401, { error: "Appaire d'abord ce téléphone avec le code affiché sur le robot." });
  // --- appareils appairés (Pairing.kt) : liste, retrait d'un autre, « me déconnecter »
  if (req.method === "GET" && p === "/api/devices") {
    const me = tokenOf(req);
    return send(res, 200, { devices: [...tokens].map(([t, d]) => ({ id: d.id, name: d.name, createdAt: d.createdAt, lastUsedAt: d.lastUsedAt, self: t === me })), expireDays: EXPIRE_DAYS });
  }
  if (req.method === "POST" && p === "/api/devices/revoke") {
    const hit = [...tokens].find(([, d]) => d.id === body.id);
    if (!hit) return send(res, 400, { error: "Appareil inconnu." });
    forgetToken(hit[0]); return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/pair/forget") { forgetToken(tokenOf(req)); return send(res, 200, { ok: true }); }
  // --- journal : lecture filtrée, export texte, réglage de la durée, effacement, erreurs remontées par le téléphone
  if (req.method === "GET" && p === "/api/logs") {
    const min = { I: 0, A: 1, E: 2 }[String(url.searchParams.get("min") || "I").toUpperCase()] || 0;
    const q = auto.norm(String(url.searchParams.get("q") || "").slice(0, 80));
    const max = Math.max(1, Math.min(1000, Number(url.searchParams.get("max")) || 300));
    const out = [];
    for (let i = journal.length - 1; i >= 0 && out.length < max; i--) {
      const e = journal[i];
      if ({ I: 0, A: 1, E: 2 }[e.level] < min) continue;
      if (q && !auto.norm(e.tag + " " + e.msg).includes(q)) continue;
      out.push({ time: e.time, level: e.level, tag: e.tag, msg: e.msg });
    }
    const counts = { I: 0, A: 0, E: 0 };
    for (const e of journal) counts[e.level]++;
    let size = 0; try { size = fs.statSync(JOURNAL_FILE).size; } catch (_) {}
    return send(res, 200, { entries: out, counts, total: journal.length, days: jDays(), sizeKB: Math.round(size / 1024) });
  }
  if (req.method === "GET" && p === "/api/logs/export") {
    const head = "Journal Bae best bae cuisine · exporté le " + jStamp(new Date()) + " · conservation " + jDays() + " jour(s)\nNiveaux : I = info, A = attention, E = erreur\n\n";
    const d = new Date(), name = "journal-robot-" + d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()) + "-" + pad(d.getHours()) + pad(d.getMinutes()) + ".txt";
    res.writeHead(200, { "Content-Type": "text/plain; charset=utf-8", "Content-Disposition": 'attachment; filename="' + name + '"', "Cache-Control": "no-store" });
    return res.end(head + journal.map((e) => jLine(e) + "\n").join(""));
  }
  if (req.method === "POST" && p === "/api/logs/settings") {
    const days = Math.round(Number(body.days));
    if (!(days >= 1 && days <= 90)) return send(res, 400, { error: "Durée de 1 à 90 jours." });
    user.journal = { days }; saveUser(); jPurge();
    jlog("I", "journal", "conservation : " + days + " jour(s)");
    return send(res, 200, { ok: true, days });
  }
  if (req.method === "POST" && p === "/api/logs/clear") {
    journal.length = 0; jPurge();
    jlog("I", "journal", "journal effacé depuis le téléphone");
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/logs") {   // erreur JavaScript ou incohérence vue par le téléphone
    if (limited("logs:" + ip, 20, 60000)) return send(res, 429, { error: "Trop d'entrées." });
    const lvl = body.level === "E" ? "E" : "A";
    jlog(lvl, "téléphone", String(body.msg || "").slice(0, 500) + (body.where ? " (" + String(body.where).slice(0, 120) + ")" : ""));
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/favorite") {
    if (!BY_ID.has(body.id)) return send(res, 404, { error: "Recette introuvable" });
    if (body.on) favorites.add(body.id); else favorites.delete(body.id);
    recipesCache = null;
    saveUser();
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/settings") {
    const s = user.settings, b = body.settings || {};
    if (b.ntfy) { s.ntfy.on = !!b.ntfy.on; if (b.ntfy.newTopic) s.ntfy.topic = "bae-" + crypto.randomBytes(9).toString("hex"); }
    if (Array.isArray(b.diet)) s.diet = [...new Set(b.diet.map(String).filter((x) => /^[a-z]{2,20}$/.test(x)))].slice(0, 20);
    if (Array.isArray(b.fridge)) s.fridge = [...new Set(b.fridge.map((x) => String(x).trim().slice(0, 40)).filter(Boolean))].slice(0, 250);
    if (Array.isArray(b.exclude)) s.exclude = [...new Set(b.exclude.map((x) => String(x).trim().toLowerCase().slice(0, 40)).filter(Boolean))].slice(0, 40);
    if (b.nutrition) s.nutrition = { kcal: Math.max(1000, Math.min(5000, Math.round(+b.nutrition.kcal) || 2000)), dinnerShare: Math.max(15, Math.min(60, Math.round(+b.nutrition.dinnerShare) || 35)), protein: Math.max(0, Math.min(300, Math.round(+b.nutrition.protein) || 0)),
      persons: (Array.isArray(b.nutrition.persons) ? b.nutrition.persons : []).slice(0, 2).filter((x) => x && typeof x === "object").map((x) => ({ name: String(x.name || "").slice(0, 20), sex: x.sex === "h" || x.sex === "f" ? x.sex : "", age: +x.age > 0 ? Math.max(10, Math.min(100, Math.round(+x.age))) : 0, height: +x.height > 0 ? Math.max(100, Math.min(230, Math.round(+x.height))) : 0, weight: +x.weight > 0 ? Math.max(25, Math.min(250, Math.round(+x.weight))) : 0, sport: Math.max(0, Math.min(30, Math.round(+x.sport) || 0)), goal: ["perdre", "garder", "prendre"].includes(x.goal) ? x.goal : "garder" })) };
    if (b.kid !== undefined) s.kid = !!b.kid;
    bump();
    return send(res, 200, { settings: s });
  }
  if (req.method === "POST" && p === "/api/ntfy-test") {
    if (!user.settings.ntfy.on) return send(res, 409, { error: "Active d'abord les alertes." });
    ntfy("Bae Cuisine", "Test : les alertes arrivent bien sur ce téléphone.", 3);
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/week") {
    const w = body.week || {};
    const arr = (x) => (Array.isArray(x) ? x : []);   // une chaîne à la place d'un tableau casserait tous les téléphones
    user.week = { n: Math.max(1, Math.min(7, Math.round(+w.n) || 5)), people: Math.max(1, Math.min(20, Math.round(+w.people) || 2)), maxMin: Math.max(0, Math.min(240, Math.round(+w.maxMin) || 0)),
      ids: arr(w.ids).filter((id) => BY_ID.has(id)).slice(0, 7),
      locked: arr(w.locked).filter((id) => BY_ID.has(id)).slice(0, 7), checked: arr(w.checked).map(String).slice(0, 300), extra: arr(w.extra).map((x) => String(x).slice(0, 80)).slice(0, 60), healthy: !!w.healthy,
      themes: (Array.isArray(w.themes) ? w.themes : []).filter((x) => ["france", "medit", "asie", "orient", "ameriques", "reconfort", "famille", "vege", "poisson", "leger"].includes(x)).slice(0, 10),
      course: { entree: !!(w.course && w.course.entree), dessert: !!(w.course && w.course.dessert) },
      starters: (Array.isArray(w.starters) ? w.starters : []).filter((id) => BY_ID.has(id)).slice(0, 7),
      desserts: (Array.isArray(w.desserts) ? w.desserts : []).filter((id) => BY_ID.has(id)).slice(0, 7) };
    bump();
    return send(res, 200, { ok: true, rev: user.rev });
  }
  // recette publique cookomix.com lue par le robot (comme Cookomix.kt) : pages /recettes/ de cookomix.com seulement
  if (req.method === "POST" && p === "/api/import/cookomix") {
    const raw = String(body.url || "").trim().split("#")[0].split("?")[0];
    if (!/^https:\/\/(www\.)?cookomix\.com\/recettes\/[a-z0-9][a-z0-9-]{0,150}\/?$/.test(raw) || raw.includes("/categories/"))
      return send(res, 400, { error: "Colle le lien d'une recette cookomix.com (https://www.cookomix.com/recettes/…)." });
    const page = raw.replace("://cookomix.com", "://www.cookomix.com").replace(/\/?$/, "/");
    let html;
    try { const r = await fetch(page, { headers: { "User-Agent": "BaeCuisine (simulateur)", Accept: "text/html" }, signal: AbortSignal.timeout(20000) }); if (!r.ok) throw new Error(); html = (await r.text()).slice(0, 3 * 1024 * 1024); }
    catch (_) { return send(res, 502, { error: "Cookomix ne répond pas : vérifie le Wi-Fi du robot, puis réessaie." }); }
    const clean = (s) => String(s || "").replace(/<[^>]+>/g, " ").replace(/&nbsp;/g, " ").replace(/&#039;/g, "'").replace(/&rsquo;/g, "’").replace(/&amp;/g, "&").replace(/&quot;/g, '"').replace(/&deg;/g, "°").replace(/\s+/g, " ").trim();
    const find = (n) => !n ? null : Array.isArray(n) ? n.map(find).find(Boolean) || null : typeof n === "object" ? ((n["@type"] === "Recipe" || (Array.isArray(n["@type"]) && n["@type"].includes("Recipe"))) ? n : find(n["@graph"])) : null;
    let rec = null;
    for (const m of html.matchAll(/<script[^>]*application\/ld\+json[^>]*>([\s\S]*?)<\/script>/gi)) { try { rec = find(JSON.parse(m[1])); } catch (_) {} if (rec) break; }
    const units = { grammes: "g", gramme: "g", kilogrammes: "kg", kilogramme: "kg", millilitres: "ml", millilitre: "ml", centilitres: "cl", centilitre: "cl", litres: "l", litre: "l" };
    const ing = (s) => { s = clean(s); const i = s.lastIndexOf(" - "); if (i < 0) return s; const name = s.slice(0, i).trim(), a = s.slice(i + 3).trim(); if (!a) return name;
      const m = /^(\d+(?:[.,]\d+)?|\d+\/\d+)\s*(.*)$/.exec(a); if (!m) return name + " (" + a + ")"; return [m[1], units[m[2].toLowerCase()] || m[2], name].filter(Boolean).join(" "); };
    const steps = (function flat(v) { return typeof v === "string" ? v.split(/\n+/) : Array.isArray(v) ? v.flatMap((s) => typeof s === "string" ? [s] : s && s.itemListElement ? flat(s.itemListElement) : [clean(s && (s.text || s.name))]) : []; })(rec && rec.recipeInstructions)
      .map((t) => clean(t).replace(/\b(du|le|au|ton|votre) Thermomix\b/gi, "$1 robot")).filter((t) => t && !/^(ajoute[rz]? le couvercle|retire[rz]? le gobelet|placer le gobelet|mettre le gobelet)/i.test(t));
    if (!rec || !rec.name || !steps.length) return send(res, 422, { error: "Pas de recette lisible sur cette page." });
    const mins = (iso) => { const m = /^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?/.exec(String(iso || "")); return m ? (+m[1] || 0) * 1440 + (+m[2] || 0) * 60 + (+m[3] || 0) : 0; };
    const title = clean(rec.name).replace(/\s+(au|avec le|avec)\s+thermomix\b/i, "").replace(/\s*thermomix\b/i, "").trim() || clean(rec.name);
    const y = /\d+/.exec(clean(Array.isArray(rec.recipeYield) ? rec.recipeYield[0] : rec.recipeYield));
    return send(res, 200, { ok: true, recipe: { title, servings: y ? Math.min(20, Math.max(1, +y[0])) : 4, totalMinutes: mins(rec.totalTime) || mins(rec.prepTime) + mins(rec.cookTime),
      ingredients: (rec.recipeIngredient || []).map(ing).filter(Boolean), steps, source: page } });
  }
  // recettes créées sur le téléphone : vérifiées avec les mêmes limites que toutes les autres
  if (req.method === "POST" && p === "/api/recipes") {
    const b = body.recipe || {};
    const steps = (Array.isArray(b.steps) ? b.steps : []).slice(0, 40).filter((s) => s && typeof s === "object").map((s) => {
      const st = { text: String(s.text || "").slice(0, 600) };
      if (s.machine) { const m = manualSetting(s.machine); if (typeof m === "string") throw Object.assign(new Error(m), { status: 400 }); st.machine = m; }
      if (s.weigh && +s.weigh.grams > 0) st.weigh = { label: String(s.weigh.label || "").slice(0, 40), grams: Math.round(+s.weigh.grams) };
      st.asked = s.needsReview === true; st.reviewed = s.reviewed === true;
      return st;
    }).filter((s) => s.text || s.machine);
    const rid = /^user-[a-z0-9-]{1,40}$/.test(String(b.id || "")) ? String(b.id) : "user-" + Date.now().toString(36);
    // marque « réglage à vérifier » (ReviewMarks.resolve du robot) : demandée par le brouillon, ou gardée d'un réglage
    // identique de la version précédente, sauf validation explicite (reviewed)
    const key = (m) => [m.program, m.seconds, m.speed || 0, m.tempC || 0, !!m.reverse, m.accessory || "blade", m.pulses || 0].join("|");
    const prev = user.recipes.find((x) => x.id === rid);
    const pool = prev ? (prev.steps || []).filter((s) => s.machine && s.needsReview).map((s) => key(s.machine)) : [];
    for (const s of steps) {
      const k = s.machine ? pool.indexOf(key(s.machine)) : -1; if (k >= 0) pool.splice(k, 1);
      if (s.machine && !s.reviewed && (s.asked || k >= 0)) s.needsReview = true;
      delete s.asked; delete s.reviewed;
    }
    const r = { id: rid, title: String(b.title || "").slice(0, 120).trim(),
      servings: Math.max(1, Math.min(20, +b.servings || 4)), totalMinutes: Math.max(0, +b.totalMinutes || 0), difficulty: 1, source: "user", image: "", tags: (Array.isArray(b.tags) ? b.tags : []).filter((t) => typeof t === "string").slice(0, 10).map((t) => t.slice(0, 30)),
      ingredients: [{ group: "", items: (Array.isArray(b.ingredients) ? b.ingredients : []).slice(0, 60).map((it) => ({ qty: String((it && it.qty) || "").slice(0, 12), unit: String((it && it.unit) || "").slice(0, 16), name: String((it && it.name) || "").slice(0, 80), note: "" })).filter((it) => it.name) }],
      steps, author: "Moi", notes: String(b.notes || "").slice(0, 1000) };
    if (!r.title || !r.steps.length) return send(res, 400, { error: "Il faut un titre et au moins une étape." });
    if (!r.steps.some((s) => s.machine)) return send(res, 400, { error: "Ajoute au moins une étape avec un réglage du robot." });
    if (!auto.safe(r)) return send(res, 400, { error: "Un réglage sort des limites de sécurité du robot (vitesse 3 max en chauffant, Turbo seulement à froid, 99 min max)." });
    // plafonds (mémoire du robot) : 150 recettes créées, 32 Ko de texte chacune
    if (JSON.stringify(r).length > 32000) return send(res, 413, { error: "Recette trop longue (32 Ko de texte maximum)." });
    if (!user.recipes.some((x) => x.id === r.id) && user.recipes.length >= 150) return send(res, 409, { error: "150 recettes créées au maximum : supprimes-en une." });
    const prep = auto.prepare(r);
    user.recipes = user.recipes.filter((x) => x.id !== r.id); user.recipes.push(r); const i = RECIPES.findIndex((x) => x.id === r.id);
    if (i >= 0) RECIPES[i] = prep; else RECIPES.push(prep); BY_ID.set(prep.id, prep); recipesCache = null;
    bump();
    return send(res, 200, { ok: true, id: r.id });
  }
  if (req.method === "POST" && p === "/api/recipes/delete") {
    if (!String(body.id).startsWith("user-")) return send(res, 400, { error: "Seules tes recettes peuvent être supprimées." });
    user.recipes = user.recipes.filter((x) => x.id !== body.id);
    const i = RECIPES.findIndex((x) => x.id === body.id); if (i >= 0) RECIPES.splice(i, 1); BY_ID.delete(body.id); recipesCache = null;
    bump();
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/notes") {
    if (!BY_ID.has(body.id)) return send(res, 404, { error: "Recette introuvable" });
    const n = noteOf(body.id);
    if (body.rating !== undefined) n.rating = Math.max(0, Math.min(5, Math.round(Number(body.rating) || 0)));
    if (body.note !== undefined) n.note = String(body.note).slice(0, 2000);
    if (body.made) n.made.push(new Date().toISOString());
    saveUser();
    return send(res, 200, { ok: true, note: n });
  }
  if (req.method === "POST" && p === "/api/cook") {
    const r0 = BY_ID.get(body.id);
    if (!r0) return send(res, 404, { error: "Recette introuvable" });
    const k = Math.max(.25, Math.min(4, Number(body.scale) || 1));
    let r = r0;
    if (k !== 1) {
      // quantités ajustées : les pesées suivent ; les temps et réglages restent ceux de la recette
      const load = (r0.ingredients || []).flatMap((g) => g.items).reduce((t, it) => {
        const q = parseFloat(String(it.qty).replace(",", ".")) || 0, u = auto.norm(it.unit || "");
        return t + (u === "kg" || u === "l" ? q * 1000 : u === "g" || u === "ml" ? q : u === "cl" ? q * 10 : 0);
      }, 0) * k;
      const base = load / k;   // une recette qui dépasse déjà 2,2 kg (partie vapeur ou four) sert de limite
      if (load > Math.max(2200, base)) return send(res, 409, { error: "Trop pour le bol : environ " + String(Math.round(load / 100) / 10).replace(".", ",") + " kg d'ingrédients (2,2 kg maximum). Fais-le en deux fois." });
      r = Object.assign({}, r0, { title: r0.title + " (×" + (Math.round(k * 100) / 100).toString().replace(".", ",") + ")", id: r0.id,
        steps: r0.steps.map((s) => s.weigh ? Object.assign({}, s, { weigh: { label: s.weigh.label, grams: Math.round(s.weigh.grams * k) } }) : s) });
    }
    // réglages importés : vérifiés une fois par recette (ReviewBook du robot), liste à montrer calculée ici
    const reviewed = Array.isArray(body.reviewed) ? body.reviewed.filter((x) => typeof x === "string").slice(0, 200) : [];
    const verified = user.verified[r0.id] || [];
    const err = engine.start(r, { hotBlendOk: !!body.hotBlendOk, reviewOk: body.reviewOk === true, reviewed, verified, from: "téléphone",
      record: (prints) => recordVerified(r0.id, r0.title, prints, "téléphone") });
    if (err === auto.REVIEW_REFUSAL) return send(res, 409, { error: err, review: auto.toCheck(r, verified) });
    return err ? send(res, 409, { error: err }) : send(res, 200, { ok: true });
  }
  // « Revérifier les réglages » d'une recette, ou de toutes
  if (req.method === "POST" && p === "/api/reviews/forget") {
    if (body.all === true) {
      const n = Object.keys(user.verified).length; user.verified = {}; saveUser();
      if (n) jlog("I", "vérification", "toutes les vérifications oubliées : " + n + " recette" + (n > 1 ? "s" : "") + " (depuis le téléphone)");
      return send(res, 200, { ok: true, recipes: n });
    }
    const id = typeof body.id === "string" ? body.id : "";
    if (!id || id.length > 200) return send(res, 400, { error: "Recette manquante." });
    const had = !!user.verified[id]; delete user.verified[id]; saveUser();
    if (had) jlog("I", "vérification", "vérifications oubliées : " + id + " (depuis le téléphone)");
    return send(res, 200, { ok: true, forgotten: had });
  }
  if (req.method === "POST" && p === "/api/control") {
    const err = engine.control(String(body.action || ""), body);
    return err ? send(res, 409, { error: err }) : send(res, 200, { ok: true });
  }
  // ⚠ MODE MANUEL — pilote moteur et chauffe. Une commande = une mini-recette d'une étape, lancée par le même moteur que
  // les recettes : bol présent, couvercle fermé, limites Safety (auto.safe), mixage chaud à confirmer, pause/stop identiques.
  // Sur le vrai robot, MachineController (Safety.kt) revérifie tout ; premier essai bol vide, utilisateur présent.
  if (req.method === "POST" && p === "/api/manual") {
    const m = manualSetting(body);
    if (typeof m === "string") return send(res, 400, { error: m });
    if (machine.lidOpen) return send(res, 409, { error: "Ferme le couvercle avant de démarrer." });
    if (m.program === "turbo" && machine.tempC >= 60) return send(res, 409, { error: "Turbo refusé : le contenu est encore à " + Math.round(machine.tempC) + " °C (60 °C maximum)." });
    const hot = ((m.program === "manuel" && !m.tempC && m.speed >= 4) || m.program === "petrir") && machine.tempC >= 60;   // Safety.kt : pétrir = vitesse 4
    const r = { id: "manuel", title: "Mode manuel · " + (String(body.label || "").slice(0, 60) || "réglage libre"), steps: [{ text: String(body.label || "").slice(0, 60) || "Réglage manuel", machine: m, stop: "auto" }],
      ingredients: [], hotBlend: hot };
    if (!auto.safe(r)) return send(res, 400, { error: "Réglage hors des limites de sécurité du robot." });
    const err = engine.start(r, { hotBlendOk: !!body.hotBlendOk, from: "téléphone" });
    return err ? send(res, 409, { error: err }) : send(res, 200, { ok: true });
  }
  // notes personnelles : lisibles seulement par un téléphone appairé
  if (req.method === "GET" && p === "/api/notes") return send(res, 200, { notes: user.notes });
  // historique des cuissons (le plus récent d'abord)
  if (req.method === "GET" && p === "/api/history") return send(res, 200, { history: user.history.slice().reverse() });
  // rappels « Prêt pour » : 20 au plus, dans les 24 h qui viennent
  if (req.method === "GET" && p === "/api/reminders") return send(res, 200, { reminders: user.reminders });
  // mise à jour envoyée depuis le PC : état de l'envoi (voir receiveUpdate)
  if (req.method === "GET" && p === "/api/update") return send(res, 200, updView());
  if (req.method === "POST" && p === "/api/reminders") {
    if (body.reminders !== undefined && (!Array.isArray(body.reminders) || body.reminders.some((x) => !x || typeof x !== "object" || Array.isArray(x)))) return send(res, 400, { error: "Rappels invalides." });
    const list = Array.isArray(body.reminders) ? body.reminders : [body];
    const now = Date.now(), add = [];
    for (const x of list.slice(0, 10)) {
      const at = Math.round(Number(x && x.at));
      if (!(at >= now + 30e3 && at < now + 24 * 3600e3)) return send(res, 400, { error: "Heure de rappel invalide (entre 30 s et 24 h à partir de maintenant)." });
      add.push({ id: crypto.randomBytes(6).toString("hex"), at, title: String(x.title || "Bae Cuisine").slice(0, 80), text: String(x.text || "").slice(0, 200), group: String(x.group || "").slice(0, 60), recipeId: String(x.recipeId || "").slice(0, 200), sent: false });
    }
    if (user.reminders.length + add.length > 20) return send(res, 409, { error: "Trop de rappels programmés (20 au plus)." });
    user.reminders.push(...add); user.reminders.sort((a, b) => a.at - b.at); bump();
    return send(res, 200, { ok: true, ids: add.map((r) => r.id) });
  }
  if (req.method === "POST" && p === "/api/reminders/delete") {
    const g = String(body.group || ""), id = String(body.id || "");
    // seuls les rappels pas encore envoyés s'effacent : les envoyés comptent dans le plafond pendant 6 h
    user.reminders = user.reminders.filter((r) => r.sent || !(g ? r.group === g : r.id === id)); bump();
    return send(res, 200, { ok: true });
  }
  // ⚠ MAINTIEN AU CHAUD À DISTANCE (accord explicite de l'utilisateur, 23/11) : réglage FIXÉ par le serveur, jamais par
  // le téléphone : 60 °C, vitesse 1 sens inverse (remue sans hacher), 5 à 60 min. Bol en place, couvercle fermé, contenu
  // pesé (pas de chauffe à vide), aucune cuisson en cours. Pause/Stop comme une recette.
  if (req.method === "POST" && p === "/api/warm") {
    const min = Math.round(Number(body.minutes));
    if (!(min >= 5 && min <= 60)) return send(res, 400, { error: "Maintien au chaud : de 5 à 60 minutes." });
    if (!machine.bowl) return send(res, 409, { error: "Mets le bol en place." });
    if (machine.lidOpen) return send(res, 409, { error: "Ferme le couvercle avant de démarrer." });
    if (machine.weightG - (machine.tareG || 0) < 150) return send(res, 409, { error: "Le bol semble vide : pas de chauffe à vide (150 g minimum)." });
    const r = { id: "manuel", title: "Maintien au chaud · 60 °C", steps: [{ text: "Maintien au chaud à 60 °C", machine: { program: "manuel", seconds: min * 60, speed: 1, tempC: 60, reverse: true, accessory: "blade", pulses: 0 }, stop: "auto" }], ingredients: [], hotBlend: false };
    if (!auto.safe(r)) return send(res, 400, { error: "Réglage hors des limites de sécurité du robot." });
    const err = engine.start(r, { hotBlendOk: false, from: "téléphone" });
    return err ? send(res, 409, { error: err }) : send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/tare") {
    machine.tareG = machine.weightG;
    return send(res, 200, { ok: true });
  }
  if (req.method === "POST" && p === "/api/sleep") {
    // le simulateur n'a pas d'écran : même refus que le robot pendant une cuisson ou une recette
    const v = engine.view();
    if (v && v.phase && v.phase !== "done") return send(res, 409, { error: "Cuisson en cours : pas de mise en veille." });
    return send(res, 200, { ok: true });
  }
  send(res, 404, { error: "Inconnu" });
}

function serveStatic(p, res) {
  const rel = p === "/" ? "index.html" : dec(p).replace(/^\/+/, "");
  if (rel.includes("\0")) { res.writeHead(400); return res.end(); }   // octet nul : fs lèverait une erreur 500
  const file = path.normalize(path.join(WEB, rel));
  if (!file.startsWith(WEB + path.sep)) { res.writeHead(403); return res.end(); }
  fs.readFile(file, (err, data) => {
    if (err) { res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" }); return res.end("Introuvable"); }
    // comme le robot : fichiers texte compressés (gzip), et 304 si le téléphone a déjà la bonne version (ETag)
    const etag = '"' + require("crypto").createHash("sha1").update(data).digest("base64").slice(0, 16) + '"';
    const headers = { "Content-Type": TYPES[path.extname(file)] || "application/octet-stream", "Cache-Control": "no-cache", "ETag": etag };
    if (res.req.headers["if-none-match"] === etag) { res.writeHead(304, headers); return res.end(); }
    if (/\.(js|css|html|svg|json|webmanifest)$/.test(file) && /\bgzip\b/.test(res.req.headers["accept-encoding"] || "")) {
      res.writeHead(200, Object.assign(headers, { "Content-Encoding": "gzip", "Vary": "Accept-Encoding" }));
      return res.end(zlib.gzipSync(data, { level: 9 }));
    }
    res.writeHead(200, headers);
    res.end(data);
  });
}

function dec(x) { try { return decodeURIComponent(x); } catch { const e = new Error("Adresse invalide"); e.status = 400; throw e; } }
http.createServer((req, res) => handle(req, res).catch((e) => { if (!e.status) console.error(e); send(res, e.status || 500, { error: e.status ? e.message : "Erreur interne" }); }))
  .listen(PORT, "0.0.0.0", () => {
    const ips = Object.values(os.networkInterfaces()).flat().filter((i) => i && i.family === "IPv4" && !i.internal).map((i) => i.address);
    console.log("Robot simulé prêt, " + RECIPES.length + " recettes.");
    jlog("I", "robot", "démarrage : " + RECIPES.length + " recettes, journal conservé " + jDays() + " jour(s)");
    console.log("Sur ce PC :        http://localhost:" + PORT);
    for (const ip of ips) console.log("Sur le téléphone : http://" + ip + ":" + PORT);
    console.log("Code d'appairage : " + PAIR_CODE + "   (sur le vrai robot : affiché à l'écran)");
  });
