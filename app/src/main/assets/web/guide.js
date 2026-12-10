/* Bae best bae cuisine — aide à la cuisine, partagée par l'appli téléphone et les maquettes :
 *  - describe()        : réglage machine expliqué en français simple
 *  - plain()           : texte de recette sans jargon (mots techniques expliqués entre parenthèses)
 *  - stepIngredients() : ingrédients (avec quantités) utilisés à une étape
 *  - scene()/sceneSvg(): schéma animé d'une étape (robot en coupe, écran du robot, ingrédients qui tombent…)
 *  - subsFor()         : ingrédients de remplacement
 *  - wish()            : « j'ai envie de… » compris en langage courant
 * Animations : CSS (transform/opacity seulement), en pause hors écran, coupées si « réduire les animations ». */
(function () {
  "use strict";
  const T = (k, ...a) => (window.I18n ? window.I18n.t(k, ...a) : k);
  const TL = (x) => (window.I18n ? window.I18n.tl(x) : x);
  const norm = (s) => (s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/œ/g, "oe").replace(/æ/g, "ae");
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
  const dur = (sec) => sec < 60 ? T("{0} secondes", sec) : sec % 60 ? T("{0} min {1} s", Math.floor(sec / 60), sec % 60) : T(sec >= 120 ? "{0} minutes" : "{0} minute", sec / 60);
  const clockTxt = (sec) => Math.floor(sec / 60) + ":" + String(sec % 60).padStart(2, "0");

  // ================================================================ réglage → mots simples
  function action(m) {
    if (!m) return null;
    if (m.program === "turbo") {
      const n = m.pulses || 1;
      return { kind: "turbo", verb: n > 1 ? T("donne {0} coups de Turbo (lame à fond, très court)", n) : T("donne 1 coup de Turbo (lame à fond, très court)") };
    }
    if (m.program === "petrir") return { kind: "knead", verb: T("pétrit la pâte") };
    if (m.program === "vapeur") return { kind: "steam", verb: T("cuit à la vapeur") };
    if (m.program === "rissoler") return { kind: "saute", verb: T("fait dorer") };
    const s = m.speed || 0, t = m.tempC || 0;
    if (m.accessory === "whisk") return { kind: "whisk", verb: t ? T("fouette en chauffant") : T("fouette") };
    if (t >= 115) return { kind: "saute", verb: m.reverse ? T("fait revenir en remuant doucement") : T("fait revenir") };
    if (t > 0) {
      if (t <= 45) return { kind: "warm", verb: T("tiédit") };
      if (s >= 4) return { kind: "blend", verb: T("mixe en chauffant") };
      return { kind: "simmer", verb: t >= 95 ? (m.reverse ? T("fait mijoter en remuant doucement") : T("fait cuire en remuant")) : T("chauffe en remuant") };
    }
    if (m.reverse) return { kind: "stir", verb: T("mélange doucement sans couper") };
    if (s <= 3) return { kind: "stir", verb: T("mélange") };
    if (s <= 6) return { kind: "chop", verb: m.seconds <= 15 ? T("hache") : T("mixe") };
    return { kind: "blend", verb: m.seconds <= 15 ? T("hache très fin") : T("mixe bien lisse") };
  }
  function describe(m) {
    const a = action(m); if (!a) return "";
    let txt = T("Le robot {0}", a.verb);
    if (m.program !== "turbo") txt += T(" pendant {0}", dur(m.seconds));
    if (m.tempC && m.program !== "rissoler") txt += T(" à {0} °C", m.tempC);
    if (m.program === "manuel") txt += m.reverse ? T(" (vitesse {0}, lame à l'envers pour ne pas couper)", m.speed) : T(" (vitesse {0})", m.speed);
    return txt + ".";
  }

  // ================================================================ jargon → mots simples
  // [mot technique, explication]. L'explication s'ajoute entre parenthèses après le mot (une fois par texte),
  // ou le remplace quand le mot n'apporte rien (« réserver » → « mettre de côté »).
  const JARGON = [
    [/\br[ée]server\b|\br[ée]servez\b/gi, "mettre de côté", "remplace"],
    [/\bgobelet(?: doseur)?\b/gi, "le petit bouchon au centre du couvercle"],
    [/\bpanier(?: de cuisson| cuiseur)?\b/gi, "la petite passoire qui se pose dans le bol"],
    [/\bvaroma\b|\bcuiseur vapeur\b|\bplateau vapeur\b/gi, "le plat vapeur qui se pose sur le couvercle"],
    [/\bsens inverse\b/gi, "la lame tourne à l'envers : elle mélange sans couper"],
    [/\bnacrer\b|\bnacr[ée]s?\b/gi, "faire revenir à sec jusqu'à ce que le riz devienne transparent"],
    [/\bfaire suer\b|\bsuer\b/gi, "cuire doucement sans faire dorer"],
    [/\bd[ée]glacer\b/gi, "verser un liquide pour décoller ce qui a attaché au fond"],
    [/\bciseler\b/gi, "couper très finement"],
    [/\b[ée]mincer\b|\b[ée]minc[ée]s?\b/gi, "couper en fines tranches"],
    [/\bjulienne\b/gi, "fins bâtonnets"],
    [/\bbrunoise\b/gi, "tout petits dés"],
    [/\bconcasser\b|\bconcass[ée]s?\b/gi, "écraser ou couper grossièrement"],
    [/\bmonter (?:les blancs )?en neige\b/gi, "fouetter jusqu'à ce que ce soit blanc, ferme et mousseux"],
    [/\bnapper\b/gi, "recouvrir d'une couche"],
    [/\babaisser\b/gi, "étaler au rouleau"],
    [/\bfraiser\b/gi, "écraser la pâte avec la paume de la main"],
    [/\bsabler\b/gi, "mélanger jusqu'à avoir comme du sable"],
    [/\bchemiser\b/gi, "tapisser de papier cuisson ou de beurre"],
    [/\b[ée]mulsionner\b/gi, "mélanger vite pour que ça devienne crémeux"],
    [/\bincorporer\b/gi, "ajouter en mélangeant"],
    [/\btorr[ée]fier\b/gi, "griller à sec, sans matière grasse"],
    [/\brissoler\b/gi, "faire dorer"],
    [/\bmijoter\b/gi, "cuire doucement, à petits bouillons"],
    [/\b(?:faire|laisser) r[ée]duire\b/gi, "laisser bouillir pour que ça épaississe"],
    [/\blier\b/gi, "épaissir"],
    [/\bflamber\b/gi, "faire brûler l'alcool"],
    [/\bparer\b/gi, "enlever les parties abîmées ou dures"],
    [/\btamiser\b/gi, "passer à travers une passoire fine"],
    [/\bbeurre pommade\b/gi, "beurre très mou, comme une crème"],
    [/\bfaire le ruban\b|\bfasse le ruban\b/gi, "couler comme un ruban épais"],
    [/\b[àa] la nappe\b/gi, "jusqu'à ce que ça recouvre le dos d'une cuillère"],
    [/\bpocher\b/gi, "cuire dans un liquide qui bout tout doucement"],
    [/\bfr[ée]missante?s?\b|\bfr[ée]missement\b/gi, "qui bout tout doucement"],
    [/\bzester\b/gi, "râper la peau"],
    [/\bbain-marie\b/gi, "un récipient posé sur de l'eau chaude"],
    [/\bgratiner\b/gi, "faire dorer le dessus au four"],
    [/\bbadigeonner\b/gi, "étaler au pinceau"],
    [/\bpointage\b/gi, "première levée de la pâte"],
    [/\bappr[êe]t\b/gi, "dernière levée de la pâte"],
    [/\bcalibre m\b/gi, "taille moyenne"],
    [/\bracler les parois\b|\bpousser (?:le hachis|la pr[ée]paration|les ingr[ée]dients)? ?vers le fond(?: du bol)?(?: [àa] l'aide de la spatule)?\b/gi, "faire redescendre avec la spatule ce qui colle aux bords"],
    [/\bmalaxer\b/gi, "pétrir"],
    [/\bblanchir\b/gi, null],   // dépend du contexte, voir plus bas
  ];
  function plain(text) {
    if (!text) return "";
    if (window.I18n && window.I18n.lang() !== "fr") return text;
    let out = text;
    const done = new Set();
    for (const [re, expl, mode] of JARGON) {
      let e = expl;
      if (e === null) e = /oeuf|jaune|sucre/.test(norm(out)) ? "fouetter jusqu'à ce que le mélange devienne pâle" : "plonger 2 à 3 minutes dans l'eau bouillante";
      out = out.replace(re, (w) => {
        const k = norm(w); if (done.has(k)) return w; done.add(k);
        return w + " (" + e + ")";
      });
    }
    return out.replace(/\bc\. ?[àa] ?c\.|\bc\.c\./gi, "cuillère à café").replace(/\bc\. ?[àa] ?s\.|\bc\.s\./gi, "cuillère à soupe");
  }

  // ================================================================ ingrédients d'une étape
  const STOP = new Set(["de", "du", "des", "la", "le", "les", "et", "en", "au", "aux", "a", "d", "l", "un", "une", "frais", "fraiche", "fraiches", "cuit", "cuits", "cuites", "moulu", "sec", "seche", "secs", "grosse", "gros", "petit", "petite", "petits", "eau"]);
  const stem = (w) => w.replace(/(aux|eaux|s|x)$/, "").slice(0, 7);
  function stepIngredients(r, step) {
    const text = " " + norm(step.orig || step.text).replace(/[^a-z0-9]+/g, " ") + " ";
    const words = new Set(text.split(" ").filter(Boolean).map(stem));
    const out = [];
    for (const g of r.ingredients || []) for (const it of g.items || []) {
      const keys = norm(it.orig || it.name).replace(/[^a-z0-9]+/g, " ").split(" ").filter((w) => w.length > 2 && !STOP.has(w));
      if (!keys.length) continue;
      if (words.has(stem(keys[0])) || (keys[1] && words.has(stem(keys[1])) && keys[0].length < 4)) out.push(it);
    }
    if (!out.length && /tous les ingredients|tout le reste|tous les autres/.test(text)) return [].concat(...(r.ingredients || []).map((g) => g.items));
    return out;
  }

  // ================================================================ schémas animés
  function handKind(text) {
    const t = norm(text);
    if (/four|enfourn|oven|bake|backofen|backen/.test(t)) return "oven";
    if (/poele|griller|frire|friteuse|plancha|barbecue|skillet|pan-fry|pan fry|pfanne|braten/.test(t)) return "pan";
    if (/refriger|frigo|congel|au frais|chill|fridge|freeze|kuhl|gefrier/.test(t)) return "fridge";
    if (/lever|reposer|attendre|mariner|proof|rest|marinate|gehen lassen|ruhen|marinier/.test(t)) return "wait";
    if (/servir|deguster|dresser|parsemer|garnir|serve|garnish|servieren|anrichten|bestreuen/.test(t)) return "serve";
    if (/couper|eplucher|emincer|trancher|laver|peler|tailler|chop|peel|slice|dice|wash|schneiden|schalen|waschen/.test(t)) return "knife";
    if (/former|faconner|etaler|rouler|abaisser|boule|shape|roll out|formen|ausrollen/.test(t)) return "shape";
    return "hand";
  }
  // étape → scène + informations affichées (écran du robot, ingrédients qui tombent, température du four…)
  function scene(step, r) {
    const m = step.machine, a = action(m);
    const info = {};
    if (m) {
      info.temp = m.program === "rissoler" ? 130 : m.program === "vapeur" ? 100 : m.tempC || 0;
      info.time = m.program === "turbo" ? 0 : m.seconds;
      info.speed = m.program === "turbo" ? "T" : m.program === "petrir" ? "P" : m.speed || 0;
      info.rev = !!m.reverse;
    }
    if (r && (step.stop === "add" || !m)) info.labels = stepIngredients(r, step).map((it) => it.name.split(/[,(]/)[0].trim().replace(/\s+/g, " ")).filter(Boolean);
    if (step.weigh) info.grams = step.weigh.grams;
    const t = norm(step.text);
    const ovenT = /(\d{3}) ?°/.exec(step.text); if (ovenT) info.oven = Number(ovenT[1]);
    const mins = /(\d+) ?(min|minutes|h|heures?)\b/.exec(t); if (mins) info.wait = mins[2].startsWith("h") ? T("{0} h", mins[1]) : T("{0} min", mins[1]);
    if (step.stop === "add" && !m) return { kind: "add", who: "toi", info };
    if (a) return { kind: step.stop === "add" ? "add" : a.kind, who: "robot", info, then: step.stop === "add" ? a.kind : null };
    return { kind: handKind(step.text), who: "toi", info };
  }

  // feuille de style des schémas, injectée une fois
  const CSS = `
.gscene{display:block;width:100%;height:auto}
.gscene .g-spin{transform-box:fill-box;transform-origin:center;animation:g-spin var(--spin,.6s) linear infinite}
.gscene .g-spin.rev{animation-direction:reverse}
.gscene .g-bob{transform-box:fill-box;transform-origin:center;animation:g-bob .5s ease-in-out infinite alternate}
.gscene .g-bub{transform-box:fill-box;animation:g-bub 1.8s linear infinite;opacity:0}
.gscene .g-steam{transform-box:fill-box;animation:g-steam 2.6s ease-out infinite;opacity:0}
.gscene .g-glow{animation:g-glow 1.6s ease-in-out infinite alternate}
.gscene .g-flick{transform-box:fill-box;transform-origin:50% 100%;animation:g-flick .35s ease-in-out infinite alternate}
.gscene .g-fall{transform-box:fill-box;animation:g-fall 3.6s cubic-bezier(.55,0,1,.45) infinite;opacity:0}
.gscene .g-squish{transform-box:fill-box;transform-origin:50% 100%;animation:g-squish 1.1s cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .g-chopk{transform-box:fill-box;transform-origin:100% 100%;animation:g-chopk .7s cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .g-roll{transform-box:fill-box;animation:g-roll 2.2s cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .g-hand{transform-box:fill-box;transform-origin:center;animation:g-hand 1.4s ease-in-out infinite}
.gscene .g-flash{animation:g-flash .6s steps(2) infinite}
.gscene .g-shake{animation:g-shake .12s linear infinite}
.gscene .g-snow{transform-box:fill-box;animation:g-snow 3s linear infinite;opacity:0}
.gscene .g-tick{transform-box:view-box;transform-origin:var(--o);animation:g-spin 4s linear infinite}
.gscene .g-blink{animation:g-blink 1s steps(2) infinite}
.gscene .d1{animation-delay:-.6s}.gscene .d2{animation-delay:-1.2s}.gscene .d3{animation-delay:-1.8s}.gscene .d4{animation-delay:-2.4s}
.gscene:not(.play) *{animation-play-state:paused!important}
@keyframes g-spin{to{transform:rotate(360deg)}}
@keyframes g-bob{from{transform:translateY(2px)}to{transform:translateY(-3px)}}
@keyframes g-bub{0%{transform:translateY(0) scale(.6);opacity:0}20%{opacity:.9}100%{transform:translateY(-26px) scale(1);opacity:0}}
@keyframes g-steam{0%{transform:translateY(6px) scale(.8);opacity:0}30%{opacity:.75}100%{transform:translateY(-22px) scale(1.25);opacity:0}}
@keyframes g-glow{from{opacity:.35}to{opacity:1}}
@keyframes g-flick{from{transform:scaleY(.82) scaleX(1.06)}to{transform:scaleY(1.08) scaleX(.94)}}
@keyframes g-fall{0%{transform:translateY(-34px);opacity:0}12%{opacity:1}62%{transform:translateY(44px);opacity:1}74%,100%{transform:translateY(50px);opacity:0}}
@keyframes g-squish{from{transform:scale(1.12,.86)}to{transform:scale(.92,1.08)}}
@keyframes g-chopk{from{transform:rotate(-14deg)}to{transform:rotate(6deg)}}
@keyframes g-roll{from{transform:translateX(-22px)}to{transform:translateX(22px)}}
@keyframes g-hand{0%,100%{transform:rotate(-6deg)}50%{transform:rotate(6deg)}}
@keyframes g-flash{0%{opacity:1}100%{opacity:.25}}
@keyframes g-shake{0%{transform:translate(0,0)}25%{transform:translate(.8px,-.6px)}50%{transform:translate(-.8px,.4px)}75%{transform:translate(.6px,.8px)}100%{transform:translate(0,0)}}
@keyframes g-snow{0%{transform:translateY(-10px);opacity:0}20%{opacity:1}100%{transform:translateY(40px);opacity:0}}
@keyframes g-blink{0%{opacity:1}100%{opacity:.2}}
@media (prefers-reduced-motion:reduce){.gscene *{animation:none!important}.gscene .g-fall,.gscene .g-bub,.gscene .g-steam,.gscene .g-snow{opacity:.9}}
`;
  if (typeof document !== "undefined" && !document.getElementById("gscene-css")) {
    const st = document.createElement("style"); st.id = "gscene-css"; st.textContent = CSS; document.head.appendChild(st);
  }
  // lance les animations seulement quand le schéma est à l'écran (économie de batterie et de processeur)
  let io = null;
  function observe(root) {
    const els = (root || document).querySelectorAll(".gscene:not([data-o])");
    if (!("IntersectionObserver" in window)) { els.forEach((e) => e.classList.add("play")); return; }
    io = io || new IntersectionObserver((es) => es.forEach((e) => e.target.classList.toggle("play", e.isIntersecting)), { rootMargin: "80px" });
    els.forEach((e) => { e.dataset.o = "1"; io.observe(e); });
  }

  // ---- dessin
  const INK = "#1d1712";
  const P = { body: "#fbfaf7", body2: "#e7e2da", steel1: "#d9dee5", steel2: "#9aa3ad", screen: "#14161a", glow: "#ff8a3d", wood1: "#c98f57", wood2: "#a86f3d" };
  const defs = (id) => `<defs>
    <linearGradient id="${id}w" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff4e4"/><stop offset="1" stop-color="#ffe1bd"/></linearGradient>
    <linearGradient id="${id}s" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="${P.steel2}"/><stop offset=".45" stop-color="${P.steel1}"/><stop offset="1" stop-color="#8b949f"/></linearGradient>
    <linearGradient id="${id}b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${P.body}"/><stop offset="1" stop-color="${P.body2}"/></linearGradient>
    <radialGradient id="${id}h" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="#ffb35c"/><stop offset="1" stop-color="#ff5a1f" stop-opacity="0"/></radialGradient>
    <clipPath id="${id}c"><path d="M93 58 L147 58 L142 92 L98 92 Z"/></clipPath>
  </defs>`;
  const backdrop = (id) => `<rect width="240" height="160" fill="url(#${id}w)"/><rect y="136" width="240" height="24" fill="${P.wood1}"/><rect y="136" width="240" height="3" fill="${P.wood2}"/>`;
  // robot en coupe : on voit l'intérieur du bol (contenu, lame), l'écran affiche le réglage
  function robot(id, o) {
    const temp = o.temp ? o.temp + "°" : "--", time = o.time ? clockTxt(o.time) : "", sp = o.speed !== undefined && o.speed !== 0 ? "V" + o.speed : "";
    const blade = `<g class="${o.spin ? "g-spin" + (o.rev ? " rev" : "") : ""}" style="--spin:${o.spin || 0}s"><path d="M120 86 l-12 -2 M120 86 l12 2 M120 86 l-2 -9 M120 86 l2 7" stroke="#59616b" stroke-width="2.6" stroke-linecap="round"/><circle cx="120" cy="86" r="2.2" fill="#59616b"/></g>`;
    return `<g>
      ${o.heat ? `<ellipse class="g-glow" cx="120" cy="96" rx="34" ry="10" fill="url(#${id}h)"/>` : ""}
      <path d="M66 100 Q66 92 74 92 H166 Q174 92 174 100 V132 Q174 138 168 138 H72 Q66 138 66 132 Z" fill="url(#${id}b)" stroke="${INK}" stroke-width="2.2"/>
      <rect x="90" y="102" width="60" height="26" rx="5" fill="${P.screen}" stroke="${INK}" stroke-width="1.6"/>
      <text x="96" y="114" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="9" font-weight="700" fill="${o.temp ? P.glow : "#5d636b"}">${temp}</text>
      <text x="144" y="114" text-anchor="end" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="9" font-weight="700" fill="#e9ecef">${time}</text>
      <text x="96" y="124" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="7.5" fill="#9ea6af">${sp}${o.rev ? " ↺" : ""}</text>
      ${o.grams ? `<text x="144" y="124" text-anchor="end" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="7.5" fill="#7fd6ff">${o.grams} g</text>` : ""}
      <circle cx="160" cy="115" r="5" fill="#2a2e34" stroke="${INK}" stroke-width="1.4"/><circle cx="160" cy="115" r="1.6" fill="${P.glow}"/>
      <path d="M88 52 L152 52 L146 94 L94 94 Z" fill="url(#${id}s)" stroke="${INK}" stroke-width="2.2" stroke-linejoin="round"/>
      <path d="M152 60 q14 2 12 16 q-2 10 -14 10" fill="none" stroke="${INK}" stroke-width="3"/>
      <g clip-path="url(#${id}c)"><rect x="90" y="56" width="60" height="40" fill="#cfd5dc"/>${o.inside || ""}${blade}</g>
      <path d="M93 58 L147 58 L142 92 L98 92 Z" fill="none" stroke="${INK}" stroke-width="1.4" opacity=".55"/>
      ${o.open ? `<g transform="rotate(-38 152 48)"><rect x="84" y="42" width="72" height="9" rx="4" fill="url(#${id}b)" stroke="${INK}" stroke-width="2"/><rect x="113" y="35" width="14" height="8" rx="2" fill="url(#${id}b)" stroke="${INK}" stroke-width="1.8"/></g>`
               : `<rect x="84" y="44" width="72" height="9" rx="4" fill="url(#${id}b)" stroke="${INK}" stroke-width="2"/><rect x="113" y="37" width="14" height="8" rx="2" fill="url(#${id}b)" stroke="${INK}" stroke-width="1.8"/>`}
      ${o.top || ""}
    </g>`;
  }
  const liquid = (color, level) => `<rect x="90" y="${level}" width="60" height="${96 - level}" fill="${color}"/><path d="M90 ${level} q7.5 -2.4 15 0 t15 0 t15 0 t15 0" fill="${color}" stroke="rgba(255,255,255,.45)" stroke-width="1"/>`;
  const bubbles = (y) => [0, 1, 2, 3].map((i) => `<circle class="g-bub d${i + 1}" cx="${100 + i * 12}" cy="${y}" r="${2 + (i % 2)}" fill="#fff" opacity=".85"/>`).join("");
  const steam = (x0, y, n) => Array.from({ length: n }, (_, i) => `<path class="g-steam d${i + 1}" d="M${x0 + i * 14} ${y} q-5 -6 0 -12 q5 -6 0 -12" fill="none" stroke="#fff" stroke-width="3.2" stroke-linecap="round"/>`).join("");
  const bits = (color) => [[100, 82], [110, 76], [124, 80], [134, 74], [116, 70], [130, 84]].map(([x, y], i) => `<rect class="g-bob d${i % 4 + 1}" x="${x}" y="${y}" width="6" height="5" rx="1.5" fill="${color}" stroke="${INK}" stroke-width=".8"/>`).join("");
  const label = (x, y, txt, cls, fill) => `<g class="${cls}"><rect x="${x - txt.length * 2.6 - 6}" y="${y - 9}" width="${txt.length * 5.2 + 12}" height="14" rx="7" fill="${fill || "#fff"}" stroke="${INK}" stroke-width="1.4"/><text x="${x}" y="${y + 1}" text-anchor="middle" font-family="Inter,system-ui,sans-serif" font-size="8" font-weight="700" fill="${INK}">${esc(txt)}</text></g>`;
  const tag = (x, y, txt, color) => `<g><rect x="${x}" y="${y}" width="${txt.length * 5.6 + 14}" height="16" rx="8" fill="${color}" stroke="${INK}" stroke-width="1.4"/><text x="${x + 7}" y="${y + 11.5}" font-family="Inter,system-ui,sans-serif" font-size="9" font-weight="800" fill="${INK}">${esc(txt)}</text></g>`;
  const flames = (cx, y) => [-14, 0, 14].map((dx, i) => `<path class="g-flick d${i + 1}" d="M${cx + dx} ${y} q-6 -8 0 -16 q2 6 5 7 q1 -5 -1 -9 q8 6 3 18 z" fill="${i === 1 ? "#ffcf3d" : "#ff7a2e"}" stroke="${INK}" stroke-width="1.2"/>`).join("");

  let uid = 0;
  function sceneSvg(kind, info) {
    const o = info || {}, id = "g" + (++uid);
    let s = "";
    switch (kind) {
      case "add": {
        const names = (o.labels && o.labels.length ? o.labels : ["ingrédients"]).slice(0, 3);
        s = robot(id, { open: true, inside: liquid("#f3c27a", 80), grams: o.grams, temp: o.temp, speed: 0 }) +
          names.map((n, i) => label(120, 36, n, "g-fall d" + (i * 2 + 1), ["#ffe08a", "#c9f0a6", "#ffd1b8"][i])).join("") +
          (o.grams ? tag(10, 12, "+" + o.grams + " g sur la balance", "#bfe8ff") : tag(10, 12, "ouvre · ajoute · referme", "#ffe08a"));
        break;
      }
      case "chop":
        s = robot(id, { spin: .35, inside: bits("#86c95a") + bits("#f6d36b").replace(/d(\d)/g, "d$1 x") , temp: o.temp, time: o.time, speed: o.speed }) + tag(10, 12, "hacher", "#c9f0a6");
        break;
      case "blend":
        s = robot(id, { spin: .18, heat: o.temp > 0, inside: liquid("#ff9f43", 64) + `<path class="g-spin" style="--spin:1.2s" d="M108 80 a12 6 0 1 0 24 0 a12 6 0 1 0 -24 0" fill="none" stroke="#fff" stroke-width="2" stroke-dasharray="6 5"/>`, temp: o.temp, time: o.time, speed: o.speed }) + tag(10, 12, "mixer", "#ffd1b8");
        break;
      case "stir":
        s = robot(id, { spin: 1.6, rev: o.rev, inside: liquid("#f7d38a", 72) + bits("#e39b4b"), temp: o.temp, time: o.time, speed: o.speed, rev: o.rev }) + tag(10, 12, o.rev ? "mélanger sans couper" : "mélanger", "#ffe08a");
        break;
      case "whisk":
        s = robot(id, { inside: liquid("#fffaf0", 68) + `<g class="g-spin" style="--spin:.5s"><ellipse cx="120" cy="82" rx="12" ry="5" fill="none" stroke="#59616b" stroke-width="2"/><ellipse cx="120" cy="82" rx="5" ry="9" fill="none" stroke="#59616b" stroke-width="2"/></g>`, temp: o.temp, time: o.time, speed: o.speed }) + tag(10, 12, "fouetter", "#fffaf0");
        break;
      case "simmer": case "warm":
        s = robot(id, { spin: 1.8, rev: o.rev, heat: true, inside: liquid(kind === "warm" ? "#fff3d6" : "#ff9a3c", 66) + (kind === "warm" ? "" : bubbles(90)), temp: o.temp, time: o.time, speed: o.speed, rev: o.rev,
          top: steam(106, 36, 3) }) + tag(10, 12, kind === "warm" ? "tiédir" : "mijoter", "#ffd1b8");
        break;
      case "saute":
        s = robot(id, { spin: 1.4, rev: o.rev, heat: true, inside: `<rect x="90" y="80" width="60" height="16" fill="#c9782f"/>` + bits("#a8552a"), temp: o.temp || 120, time: o.time, speed: o.speed, rev: o.rev,
          top: steam(108, 38, 2) }) + `<g class="g-flash">${[0, 1, 2].map((i) => `<path d="M${102 + i * 14} 30 l3 -6 l3 6" fill="none" stroke="#ff7a2e" stroke-width="2"/>`).join("")}</g>` + tag(10, 12, "faire revenir", "#ffc48a");
        break;
      case "steam":
        s = robot(id, { heat: true, inside: liquid("#9fd4ff", 70) + bubbles(92), temp: 100, time: o.time, speed: 0,
          top: `<rect x="80" y="22" width="80" height="20" rx="6" fill="url(#${id}b)" stroke="${INK}" stroke-width="2"/><path d="M86 30 h68" stroke="${INK}" stroke-width="1" stroke-dasharray="3 3"/>` +
            `<ellipse cx="104" cy="28" rx="8" ry="5" fill="#86c95a" stroke="${INK}" stroke-width="1.2"/><ellipse cx="124" cy="28" rx="7" ry="5" fill="#ff9f43" stroke="${INK}" stroke-width="1.2"/><ellipse cx="140" cy="28" rx="6" ry="4.5" fill="#f6d36b" stroke="${INK}" stroke-width="1.2"/>` +
            steam(96, 20, 4) }) + tag(10, 12, "vapeur", "#bfe8ff");
        break;
      case "knead":
        s = robot(id, { spin: 1.1, inside: `<ellipse class="g-squish" cx="120" cy="84" rx="18" ry="9" fill="#f1d29d" stroke="${INK}" stroke-width="1.4"/>`, time: o.time, speed: "P" }) + tag(10, 12, "pétrir", "#f1d29d");
        break;
      case "turbo":
        s = `<g class="g-shake">` + robot(id, { spin: .09, inside: bits("#86c95a"), speed: "T" }) + `</g>` +
          `<path class="g-flash" d="M190 22 L176 52 H188 L178 80 L206 42 H192 L202 22 Z" fill="#ffcf3d" stroke="${INK}" stroke-width="2" stroke-linejoin="round"/>` + tag(10, 12, "Turbo : coups très courts", "#ffcf3d");
        break;
      case "oven": {
        const t = o.oven ? o.oven + " °C" : "four chaud";
        s = `<rect x="44" y="24" width="152" height="112" rx="10" fill="url(#${id}b)" stroke="${INK}" stroke-width="2.4"/>` +
          `<rect x="58" y="50" width="124" height="74" rx="6" fill="#2b1c14" stroke="${INK}" stroke-width="2"/><rect class="g-glow" x="60" y="52" width="120" height="70" rx="5" fill="url(#${id}h)"/>` +
          `<path d="M84 104 h72 l-6 10 h-60 z" fill="#8a5a3a" stroke="${INK}" stroke-width="1.6"/><path d="M90 104 q30 -22 60 0" fill="#e0a159" stroke="${INK}" stroke-width="1.6"/>` +
          `<rect x="64" y="32" width="56" height="12" rx="3" fill="${P.screen}"/><text x="70" y="41" font-family="ui-monospace,monospace" font-size="8" font-weight="700" fill="${P.glow}">${esc(t)}</text>` +
          `<circle cx="166" cy="38" r="6" fill="#ddd" stroke="${INK}" stroke-width="1.6"/><circle cx="182" cy="38" r="6" fill="#ddd" stroke="${INK}" stroke-width="1.6"/>` +
          steam(104, 22, 3) + (o.wait ? tag(10, 12, o.wait, "#ffd1b8") : "");
        break;
      }
      case "pan":
        s = `<g class="g-shake"><ellipse cx="108" cy="104" rx="64" ry="18" fill="#3a3f46" stroke="${INK}" stroke-width="2.4"/><path d="M170 100 L224 84" stroke="${INK}" stroke-width="9" stroke-linecap="round"/>` +
          `<ellipse cx="108" cy="100" rx="40" ry="10" fill="#e3a14f" stroke="${INK}" stroke-width="1.6"/></g>` + flames(108, 136) + steam(90, 82, 3) + tag(10, 12, "à la poêle", "#ffc48a");
        break;
      case "fridge":
        s = `<rect x="78" y="14" width="84" height="122" rx="10" fill="url(#${id}b)" stroke="${INK}" stroke-width="2.4"/><path d="M78 58 h84" stroke="${INK}" stroke-width="2"/><path d="M90 28 v18 M90 70 v28" stroke="${INK}" stroke-width="4" stroke-linecap="round"/>` +
          [0, 1, 2, 3].map((i) => `<text class="g-snow d${i + 1}" x="${40 + i * 50 + (i > 1 ? 40 : 0)}" y="40" font-size="14" fill="#7fc8ff">❄</text>`).join("") + (o.wait ? tag(10, 12, o.wait, "#bfe8ff") : tag(10, 12, "au frais", "#bfe8ff"));
        break;
      case "wait":
        s = `<circle cx="120" cy="80" r="50" fill="url(#${id}b)" stroke="${INK}" stroke-width="2.6"/><circle cx="120" cy="80" r="3" fill="${INK}"/>` +
          [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11].map((i) => `<path d="M120 36 v6" stroke="${INK}" stroke-width="2" transform="rotate(${i * 30} 120 80)"/>`).join("") +
          `<path class="g-tick" style="--o:120px 80px" d="M120 80 V44" stroke="${P.glow}" stroke-width="3" stroke-linecap="round"/><path d="M120 80 L140 90" stroke="${INK}" stroke-width="3" stroke-linecap="round"/>` +
          tag(10, 12, o.wait || "laisser reposer", "#ffe08a");
        break;
      case "serve":
        s = `<ellipse cx="120" cy="116" rx="80" ry="20" fill="url(#${id}b)" stroke="${INK}" stroke-width="2.4"/><ellipse cx="120" cy="110" rx="50" ry="11" fill="#e9a65a" stroke="${INK}" stroke-width="1.6"/>` +
          `<circle cx="106" cy="104" r="4" fill="#86c95a" stroke="${INK}"/><circle cx="130" cy="106" r="3.5" fill="#86c95a" stroke="${INK}"/><circle cx="118" cy="100" r="3" fill="#ff7a5c" stroke="${INK}"/>` +
          steam(100, 88, 3) + tag(10, 12, "à table !", "#c9f0a6");
        break;
      case "knife":
        s = `<rect x="30" y="108" width="180" height="20" rx="6" fill="${P.wood1}" stroke="${INK}" stroke-width="2.2"/>` +
          `<g class="g-chopk"><path d="M70 104 L150 70 L158 78 L80 108 Z" fill="#e8ecf0" stroke="${INK}" stroke-width="2"/><path d="M150 70 L180 56" stroke="${INK}" stroke-width="9" stroke-linecap="round"/></g>` +
          [0, 1, 2, 3].map((i) => `<rect class="g-bob d${i + 1}" x="${92 + i * 14}" y="98" width="10" height="9" rx="2" fill="#86c95a" stroke="${INK}" stroke-width="1.2"/>`).join("") + tag(10, 12, "couper", "#c9f0a6");
        break;
      case "shape":
        s = `<rect x="20" y="114" width="200" height="16" rx="6" fill="${P.wood1}" stroke="${INK}" stroke-width="2.2"/><ellipse cx="120" cy="108" rx="64" ry="9" fill="#f1d29d" stroke="${INK}" stroke-width="1.8"/>` +
          `<g class="g-roll"><rect x="70" y="84" width="100" height="16" rx="8" fill="#c98b4a" stroke="${INK}" stroke-width="2"/><rect x="54" y="88" width="18" height="8" rx="4" fill="#a86f3d" stroke="${INK}" stroke-width="1.6"/><rect x="168" y="88" width="18" height="8" rx="4" fill="#a86f3d" stroke="${INK}" stroke-width="1.6"/></g>` + tag(10, 12, "étaler / façonner", "#f1d29d");
        break;
      default:
        s = `<g class="g-hand"><path d="M104 132 V86 q0 -9 8 -9 q8 0 8 9 V70 q0 -9 8 -9 q8 0 8 9 v12 q0 -9 8 -9 q8 0 8 9 v30 q0 26 -26 26 z" fill="#ffd9b8" stroke="${INK}" stroke-width="2.2"/></g>` + tag(10, 12, "à toi", "#bfe8ff");
    }
    return `<svg class="gscene" viewBox="0 0 240 160" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="${esc(kind)}">${defs(id)}${backdrop(id)}${s}</svg>`;
  }

  // ================================================================ ingrédients de remplacement
  const SUBS = [
    [/^creme (liquide|fraiche|entiere|epaisse)|^creme$/, ["crème de soja ou d'avoine", "lait de coco (goût exotique)", "yaourt grec (hors cuisson longue)"]],
    [/^beurre( doux| demi-sel)?$/, ["margarine", "huile d'olive ou de colza (≈ 80 % du poids)", "purée d'amande (pâtisserie)"]],
    [/^lait( entier| demi-ecreme)?$/, ["lait végétal (avoine, soja, amande)", "lait sans lactose"]],
    [/^oeufs?( entiers?)?$/, ["1 c. à soupe de graines de lin moulues + 3 c. à soupe d'eau par œuf (pâtisserie)", "50 g de compote par œuf (gâteaux)"]],
    [/^farine( de ble| t45| t55| type)?/, ["farine de riz + fécule (sans gluten)", "farine d'épeautre"]],
    [/^sucre( en poudre| blanc)?$/, ["sucre de coco ou rapadura", "miel ou sirop d'érable (≈ 75 % du poids)"]],
    [/^sucre roux|^cassonade|^vergeoise/, ["sucre blanc + 1 c. à café de miel", "sucre de coco"]],
    [/^miel/, ["sirop d'érable", "sirop d'agave"]],
    [/^parmesan|^pecorino|^grana/, ["grana padano", "pecorino", "levure maltée (vegan)"]],
    [/^mascarpone/, ["ricotta", "fromage frais type Philadelphia"]],
    [/^ricotta/, ["fromage frais", "brousse"]],
    [/^feta/, ["fromage de brebis frais", "tofu mariné au citron (vegan)"]],
    [/^mozzarella/, ["scamorza", "emmental râpé"]],
    [/^gruyere|^emmental|^comte/, ["emmental", "comté", "mozzarella râpée"]],
    [/^yaourt grec|^skyr/, ["yaourt nature égoutté 1 h", "fromage blanc"]],
    [/^yaourt/, ["fromage blanc", "yaourt de soja"]],
    [/^fromage blanc/, ["yaourt grec", "faisselle égouttée"]],
    [/^lait de coco/, ["crème de soja + 1 c. à soupe de coco râpée", "crème liquide"]],
    [/^creme de coco/, ["lait de coco réduit", "crème épaisse"]],
    [/^(blancs? de )?poulet|^escalope de poulet|^hauts? de cuisse/, ["dinde", "tofu ferme (vegan)", "pois chiches (vegan)"]],
    [/^dinde/, ["poulet", "veau"]],
    [/^boeuf hache|^viande hachee/, ["porc haché", "dinde hachée", "lentilles corail cuites (vegan)"]],
    [/^boeuf/, ["veau", "agneau", "seitan (vegan)"]],
    [/^agneau|^epaule d'agneau/, ["bœuf", "mouton", "chevreau"]],
    [/^porc|^echine|^filet mignon/, ["poulet", "veau"]],
    [/^lardons|^bacon|^poitrine/, ["bacon de dinde", "tofu fumé"]],
    [/^jambon/, ["blanc de dinde", "jambon de volaille"]],
    [/^chorizo/, ["merguez", "saucisse fumée", "paprika fumé + poivron (végé)"]],
    [/^saumon|^paves? de saumon/, ["truite", "cabillaud"]],
    [/^cabillaud|^colin|^lieu|^poisson blanc/, ["merlu", "lieu noir", "dorade"]],
    [/^crevettes?/, ["noix de Saint-Jacques", "calamars", "poulet en dés"]],
    [/^thon/, ["sardines", "maquereau"]],
    [/^tofu/, ["tempeh", "pois chiches", "poulet (non végé)"]],
    [/^vin blanc/, ["bouillon + 1 c. à soupe de vinaigre de cidre", "jus de raisin blanc"]],
    [/^vin rouge/, ["bouillon de bœuf + 1 c. à soupe de vinaigre balsamique", "jus de raisin noir"]],
    [/^bouillon|^cubes? de bouillon|^cubes? bouillon/, ["eau + 1 c. à café de sel et des herbes", "bouillon maison"]],
    [/^echalotes?/, ["oignon (moitié)", "oignon nouveau"]],
    [/^oignons? rouges?/, ["oignon jaune", "échalote"]],
    [/^oignons?$/, ["échalotes", "poireau (blanc)"]],
    [/^ail$|^gousses? d'?ail/, ["ail en poudre (¼ c. à café par gousse)", "échalote"]],
    [/^citrons? verts?/, ["citron jaune"]],
    [/^citrons?$/, ["citron vert", "vinaigre de cidre (1 c. à soupe)"]],
    [/^coriandre$/, ["persil plat", "basilic thaï"]],
    [/^persil/, ["coriandre", "ciboulette"]],
    [/^basilic/, ["persil + un peu de menthe", "pesto (1 c. à café)"]],
    [/^menthe/, ["basilic", "coriandre"]],
    [/^aneth/, ["fenouil (feuilles)", "ciboulette"]],
    [/^ciboulette|^ciboules?|^oignons? nouveaux?/, ["oignon nouveau", "ciboulette"]],
    [/^gingembre$/, ["gingembre en poudre (½ c. à café pour 2 cm)", "galanga"]],
    [/^citronnelle/, ["zeste de citron + 1 feuille de kaffir"]],
    [/^galanga/, ["gingembre"]],
    [/^sauce soja/, ["tamari (sans gluten)", "sauce soja allégée en sel"]],
    [/^sauce poisson/, ["sauce soja + 1 pincée de sel", "sauce huître"]],
    [/^sauce huitre/, ["sauce soja + 1 pincée de sucre", "sauce hoisin"]],
    [/^vinaigre de riz/, ["vinaigre de cidre + 1 pincée de sucre"]],
    [/^vinaigre balsamique/, ["vinaigre de vin + 1 pincée de sucre"]],
    [/^huile d'olive/, ["huile de colza", "huile de tournesol"]],
    [/^huile( neutre| de tournesol| de colza)?$/, ["huile d'olive douce", "huile de pépins de raisin"]],
    [/^huile de sesame/, ["huile neutre + quelques graines de sésame grillées"]],
    [/^moutarde/, ["moutarde à l'ancienne", "wasabi (très peu)"]],
    [/^concentre de tomate/, ["coulis de tomate (3 fois plus)", "ketchup (1 pour 1, plus sucré)"]],
    [/^tomates? (concassees|pelees)/, ["coulis de tomate", "tomates fraîches mûres"]],
    [/^tomates?$/, ["tomates en conserve", "tomates cerises"]],
    [/^pommes? de terre/, ["patate douce", "céleri-rave"]],
    [/^patates? douces?/, ["butternut", "carotte"]],
    [/^courgettes?/, ["aubergine", "concombre (cru)"]],
    [/^aubergines?/, ["courgette"]],
    [/^potiron|^butternut|^potimarron/, ["butternut", "potimarron", "patate douce"]],
    [/^epinards?/, ["blettes", "roquette", "chou kale"]],
    [/^poivrons?/, ["piquillos en bocal", "tomates"]],
    [/^champignons?/, ["shiitake", "pleurotes", "champignons séchés réhydratés"]],
    [/^petits pois/, ["fèves", "edamame", "haricots verts"]],
    [/^riz( basmati| jasmin| long)?$/, ["riz basmati", "riz jasmin", "quinoa"]],
    [/^riz rond|^riz arborio|^riz a risotto/, ["riz carnaroli", "orge perlé"]],
    [/^pates|^spaghettis?|^tagliatelles|^penne|^macaronis?/, ["pâtes sans gluten", "pâtes complètes"]],
    [/^nouilles de riz/, ["vermicelles de riz", "spaghettis"]],
    [/^semoule/, ["boulgour", "quinoa"]],
    [/^pois chiches/, ["haricots blancs", "lentilles"]],
    [/^lentilles corail/, ["lentilles jaunes", "pois cassés (cuisson plus longue)"]],
    [/^lentilles/, ["pois chiches", "haricots rouges"]],
    [/^haricots rouges/, ["haricots noirs", "haricots blancs"]],
    [/^amandes( en poudre)?/, ["noisettes en poudre", "noix de cajou"]],
    [/^noisettes/, ["amandes", "noix de pécan"]],
    [/^noix de cajou/, ["cacahuètes", "amandes"]],
    [/^cacahuetes|^beurre de cacahuete/, ["purée d'amande", "purée de noix de cajou"]],
    [/^tahini|^puree de sesame/, ["purée de cajou", "beurre de cacahuète (goût différent)"]],
    [/^chocolat noir/, ["chocolat au lait (moins de sucre ajouté)", "cacao en poudre + beurre"]],
    [/^cacao/, ["chocolat noir fondu (≈ 3 fois plus)"]],
    [/^levure chimique|^poudre a lever/, ["½ c. à café de bicarbonate + 1 c. à café de jus de citron"]],
    [/^levure (boulangere|de boulanger|fraiche|seche)/, ["levure fraîche ↔ sèche : 10 g de fraîche = 4 g de sèche"]],
    [/^gelatine/, ["agar-agar (2 g pour 500 ml, à faire bouillir)"]],
    [/^fecule|^maizena/, ["farine (2 fois plus)", "fécule de pomme de terre"]],
    [/^chapelure/, ["biscottes mixées", "flocons d'avoine mixés"]],
    [/^mirin/, ["vinaigre de riz + sucre", "saké + sucre"]],
    [/^garam masala/, ["curry en poudre + 1 pincée de cannelle"]],
    [/^ras el hanout/, ["cumin + coriandre + cannelle + curcuma"]],
    [/^paprika fume/, ["paprika doux + 1 goutte de fumée liquide", "piment chipotle"]],
    [/^cumin/, ["carvi", "coriandre moulue"]],
    [/^piments? oiseaux?|^piment$/, ["piment d'Espelette", "flocons de piment"]],
    [/^safran/, ["curcuma (couleur seulement)"]],
    [/^pate de curry/, ["curry en poudre + ail + gingembre + citronnelle"]],
    [/^gochujang/, ["sriracha + miso + 1 pincée de sucre"]],
  ];
  function subsFor(name) {
    const n = norm(name).trim();
    for (const [re, alts] of SUBS) if (re.test(n)) return alts.map(TL);
    return null;
  }

  // ================================================================ petits pots d'assaisonnement à la place du frais
  // per : cuillères à café pour UNE unité (g, ml, cc, cs, brin, feuille, gousse, botte, poignee, morceau, cm, piece, pincee).
  // Doses usuelles (séché = un tiers du frais), à ajuster en goûtant. Même table sur l'écran du robot (petits-pots.json).
  const LEAFY = { g: 1 / 3, cs: 1, cc: 1 / 3, botte: 6, brin: 1 / 3, feuille: 1 / 8, poignee: 3, pincee: .05 };
  const WOODY = { g: 1 / 2, cs: 1, cc: 1 / 3, botte: 6, brin: 1 / 2, feuille: 1 / 8, poignee: 2, pincee: .05 };
  const DRY = /sech|moulu|poudre|graines?|lyophil/.source;
  const EARLY = "en début de cuisson plutôt qu'à la fin";
  const POTS = [
    { pot: "Ciboulette séchée", re: /^ciboulette/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Persil séché", re: /^persil(?!s? tuber)/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Basilic séché", re: /^basilic/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Coriandre séchée", re: /^coriandre/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Menthe séchée", re: /^menthe/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Aneth séché", re: /^aneth/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Cerfeuil séché", re: /^cerfeuil(?! tuber)/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Estragon séché", re: /^estragon/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Origan séché", re: /^(origan|marjolaine)/, not: DRY, per: LEAFY, tip: EARLY },
    { pot: "Thym séché", re: /^thym/, not: DRY, per: WOODY, tip: EARLY },
    { pot: "Romarin séché", re: /^romarin/, not: DRY, per: WOODY, tip: EARLY },
    { pot: "Sauge séchée", re: /^sauge/, not: DRY, per: { g: .4, cs: 1, cc: 1 / 3, botte: 5, brin: 1 / 2, feuille: 1 / 6 }, tip: EARLY },
    { pot: "Herbes de Provence", re: /^(thym|romarin|origan|marjolaine|sarriette)/, not: DRY, per: WOODY, tip: EARLY },
    { pot: "Laurier séché", re: /^laurier/, not: DRY, per: { feuille: 1, piece: 1 }, tip: "à retirer avant de mixer", count: "feuille de laurier séchée" },
    { pot: "Ail en poudre", re: /^ail(?! des ours| noir)\b|^gousses? d'ail/, not: /sech|poudre|semoule/.source, per: { gousse: 1 / 4, piece: 1 / 4, g: 1 / 20, cs: 3 / 4, cc: 1 / 4 }, tip: "pas besoin de le faire revenir" },
    { pot: "Oignon en poudre", re: /^oignons?(?! nouveau| grelot| frit| ?blancs? frais)\b/, not: /sech|poudre|semoule|frit|grelot|nouveau|confit/.source, per: { piece: 3, g: 3 / 100, cs: 1 / 3, cc: 1 / 9 }, tip: "pour le goût, pas la texture" },
    { pot: "Oignon en poudre", re: /^echalotes?/, not: /sech|poudre|frit/.source, per: { piece: 1, g: 1 / 30, cs: 1 / 3 }, tip: "pour le goût, pas la texture" },
    { pot: "Gingembre moulu", alias: ["Gingembre en poudre"], re: /^gingembre/, not: /sech|moulu|poudre|confit|marine/.source, per: { g: 1 / 24, cm: 1 / 4, morceau: 1 / 2, piece: 1 / 2, cs: 1 / 4, cc: 1 / 12 }, tip: "" },
    { pot: "Piment en poudre", alias: ["Piment"], re: /^piments?(?! d'espelette| de cayenne)/, not: /sech|poudre|flocon|moulu|sauce|pate|doux|espelette|cayenne/.source, per: { piece: 1 / 4, g: 1 / 40 }, tip: "goûte avant d'en remettre" },
    { pot: "Citronnelle séchée", re: /^citronnelle/, not: DRY, per: { brin: 1, piece: 1, g: 1 / 12, cs: 1 / 3 }, tip: "à infuser" },
    { pot: "Extrait de vanille", alias: ["Vanille"], re: /^vanille\b|^gousses? de vanille/, not: /extrait|arome|sucre|poudre|glace|flan|creme/.source, per: { gousse: 1, piece: 1 }, tip: "à ajouter hors du feu" },
    { pot: "Bouillon en poudre", alias: ["Bouillon"], re: /^(bouillon|fond) (de|d')/, not: /poudre|cubes?\b|concentr/.source, per: { g: 1 / 250, ml: 1 / 250 }, tip: "dans la même quantité d'eau chaude" },
    { pot: "Bouillon en poudre", alias: ["Bouillon"], re: /^(cubes? (de )?)?bouillon/, not: /poudre|pret a|prepare/.source, per: { cube: 2, piece: 2 }, tip: "un cube = 2 c. à café de poudre" },
    { pot: "Curry en poudre", alias: ["Curry"], re: /^pate (de |a )?curry/, not: "", per: { cs: 2, cc: 2 / 3, g: 1 / 8 }, tip: "avec un filet d'huile" },
    { pot: "Curry en poudre", alias: ["Curry"], re: /^garam masala/, not: "", per: { cc: 1, cs: 3, g: 1 / 2, pincee: .06 }, tip: "un peu plus doux" },
    { pot: "Garam masala", re: /^curry/, not: /pate|feuille/.source, per: { cc: 1, cs: 3, g: 1 / 2, pincee: .06 }, tip: "ajoute une pincée de curcuma" },
    { pot: "Cumin moulu", alias: ["Cumin"], re: /^(graines? de cumin|cumin)/, not: /moulu|poudre|noir/.source, per: { cc: 3 / 4, cs: 9 / 4, g: .4, pincee: .05 }, tip: "" },
    { pot: "Coriandre moulue", re: /^(graines? de coriandre)/, not: /moulu|poudre/.source, per: { cc: 3 / 4, cs: 9 / 4, g: .5, pincee: .05 }, tip: "" },
    { pot: "Paprika", re: /^(paprika fume|piment d'espelette|piments?,? doux)/, not: "", per: { cc: 1, cs: 3, g: 2 / 5, pincee: .06 }, tip: "" },
    { pot: "Cannelle moulue", alias: ["Cannelle"], re: /^(batons? de cannelle|cannelle)/, not: /moulu|poudre/.source, per: { piece: 1 / 2, cc: 1, g: .4 }, tip: "" },
    { pot: "Muscade moulue", alias: ["Muscade"], re: /^(noix de )?muscade/, not: /moulu|poudre/.source, per: { pincee: .06, cc: 1, piece: 1 / 4 }, tip: "" },
    { pot: "Curcuma", re: /^safran/, not: "", per: { pincee: .12, dose: .25, piece: .25 }, tip: "pour la couleur, le goût est différent" },
  ];
  const POT_PREFIX = /^(brins?|branches?|tiges?|feuilles?|gousses?|bouquets?|bottes?|poignees?|morceaux?|cubes?|pincees?) (?:de |d')/;
  function potUnit(u) {
    if (!u) return "piece";
    if (/^(g|gr|grammes?)$/.test(u)) return "g";
    if (/^(kg|ml|cl|l)$/.test(u)) return u;
    if (/^c\.? ?c|^c(uil)?(lere)?s?\.? ?a ?c|cafe/.test(u)) return "cc";
    if (/^c\.? ?s|^c(uil)?(lere)?s?\.? ?a ?s|soupe/.test(u)) return "cs";
    for (const [k, v] of [["pincee", "pincee"], ["botte", "botte"], ["bouquet", "botte"], ["poignee", "poignee"], ["brin", "brin"], ["branche", "brin"], ["tige", "brin"], ["feuille", "feuille"], ["gousse", "gousse"], ["cube", "cube"], ["morceau", "morceau"]]) if (u.startsWith(k)) return v;
    return u;
  }
  function potQty(s) {
    const t = String(s || "").trim().replace("½", "1/2").replace("¼", "1/4").replace("¾", "3/4"), num = (x) => parseFloat(x.replace(",", "."));
    let m;
    if ((m = /^(\d+)\s+(\d+)\s*\/\s*(\d+)/.exec(t))) return +m[1] + m[2] / m[3];
    if ((m = /^(\d+)\s*\/\s*(\d+)/.exec(t))) return m[1] / m[2];
    if ((m = /^(\d+(?:[.,]\d+)?)\s*(?:-|a|à)\s*(\d+(?:[.,]\d+)?)/.exec(t))) return num(m[2]);
    return (m = /^\d+(?:[.,]\d+)?/.exec(t)) ? num(m[0]) : 0;
  }
  // dose lisible à partir de cuillères à café
  function potDose(tsp) {
    if (tsp < .12) return T("1 pincée");
    const frac = (v) => { const w = Math.floor(v), f = { 1: "¼", 2: "½", 3: "¾" }[Math.round((v - w) * 4)] || ""; return w === 0 ? f : f ? w + " " + f : String(w); };
    if (tsp < 2.75) return T("{0} c. à café", frac(tsp <= 1 ? Math.max(.25, Math.round(tsp * 4) / 4) : Math.round(tsp * 2) / 2));
    return T("{0} c. à soupe", frac(Math.max(1, Math.round(tsp / 3 * 2) / 2)));
  }
  // pots qui remplacent cet ingrédient {qty, unit, name} ; owned : ceux qu'on a (tous si absent)
  function potsFor(it, owned, scale) {
    let name = norm(it.orig || it.name).replace(/[’ʼ]/g, "'").trim(), unit = potUnit(norm(it.unit).replace(/[’ʼ]/g, "'").trim());
    const p = POT_PREFIX.exec(name);
    if (p) { name = name.slice(p[0].length); if (unit === "piece") unit = potUnit(p[1]); }
    let n = potQty(it.qty) * (scale || 1);
    if (unit === "kg") { n *= 1000; unit = "g"; } else if (unit === "cl") { n *= 10; unit = "ml"; } else if (unit === "l") { n *= 1000; unit = "ml"; }
    const l = window.I18n ? window.I18n.lang() : "fr";
    return POTS.filter((x) => (!owned || owned.includes(x.pot) || (x.alias || []).some((a) => owned.includes(a))) && x.re.test(name) && !(x.not && new RegExp(x.not).test(name))).map((x) => {
      const k = x.per[unit], dispPot = TL(x.pot);
      const low = l === "de" ? dispPot : dispPot[0].toLowerCase() + dispPot.slice(1);
      const of = l === "fr" ? ((/^[aeiouéèêyh]/.test(low) ? "d'" : "de ") + low) : low;
      const text = k === undefined || !(n > 0) ? T("{0}, à ton goût", low)
        : x.count ? Math.max(1, Math.round(n * k)) + " " + TL(x.count)
        : (l === "fr" ? "≈ " + potDose(n * k) + " " + of : T("≈ {0} {1}", potDose(n * k), low));
      return { pot: x.pot, text, tip: x.tip ? TL(x.tip) : "" };
    }).filter((x, i, l) => { const same = l.filter((y) => y.pot === x.pot); return (same.find((y) => /^[≈\d]/.test(y.text)) || same[0]) === x; });
  }

  // ================================================================ « j'ai envie de… » compris en langage courant
  // ingrédients en plusieurs mots, reconnus d'un bloc
  const MULTI = ["pomme de terre", "pommes de terre", "patate douce", "patates douces", "lait de coco", "creme fraiche", "pois chiches", "fruits rouges", "noix de coco",
    "fruits de mer", "haricots verts", "haricots rouges", "haricots blancs", "petits pois", "chou fleur", "chou-fleur", "beurre de cacahuete", "sauce soja", "boeuf hache", "viande hachee",
    "lentilles corail", "fromage blanc", "chocolat blanc", "chocolat noir", "pate feuilletee", "pate brisee", "cordon bleu", "steak hache", "blanc de poulet", "noix de cajou", "riz au lait",
    "sweet potato", "sweet potatoes", "coconut milk", "peanut butter", "soy sauce", "dark chocolate", "green beans", "red lentils", "ground beef",
    "susskartoffel", "kokosmilch", "erdnussbutter", "sojasauce", "hackfleisch", "grune bohnen"];
  const SYN = {
    poulet: ["poulet", "volaille", "dinde"], chicken: ["poulet", "volaille", "dinde"], hahnchen: ["poulet", "volaille", "dinde"], huhn: ["poulet", "volaille", "dinde"],
    volaille: ["poulet", "volaille", "dinde", "canard"], viande: ["boeuf", "veau", "porc", "agneau", "poulet", "dinde", "canard", "saucisse", "jambon", "lardon"],
    meat: ["boeuf", "veau", "porc", "agneau", "poulet", "dinde", "canard", "saucisse", "jambon", "lardon"], fleisch: ["boeuf", "veau", "porc", "agneau", "poulet", "dinde", "canard", "saucisse", "jambon", "lardon"],
    poisson: ["saumon", "cabillaud", "colin", "thon", "poisson", "lieu", "truite", "merlu", "dorade", "sardine", "maquereau"],
    fish: ["saumon", "cabillaud", "colin", "thon", "poisson", "lieu", "truite", "merlu", "dorade", "sardine", "maquereau"],
    fisch: ["saumon", "cabillaud", "colin", "thon", "poisson", "lieu", "truite", "merlu", "dorade", "sardine", "maquereau"],
    "fruits de mer": ["crevette", "moule", "calamar", "saint-jacques", "fruits de mer"], seafood: ["crevette", "moule", "calamar", "saint-jacques", "fruits de mer"],
    pates: ["pates", "spaghetti", "tagliatelle", "penne", "macaroni", "lasagne", "nouille", "gnocchi", "fusilli", "linguine"],
    pasta: ["pates", "spaghetti", "tagliatelle", "penne", "macaroni", "lasagne", "nouille", "gnocchi", "fusilli", "linguine"],
    nudel: ["pates", "spaghetti", "tagliatelle", "penne", "macaroni", "lasagne", "nouille", "gnocchi", "fusilli", "linguine"],
    nudeln: ["pates", "spaghetti", "tagliatelle", "penne", "macaroni", "lasagne", "nouille", "gnocchi", "fusilli", "linguine"],
    kasenudeln: ["pates", "spaghetti", "tagliatelle", "penne", "macaroni", "lasagne", "fromage", "parmesan", "emmental", "cheddar"],
    riz: ["riz", "risotto"], rice: ["riz", "risotto"], reis: ["riz", "risotto"],
    legume: ["legume", "courgette", "carotte", "poireau", "brocoli", "chou", "epinard", "poivron", "aubergine", "haricot", "potiron"],
    vegetable: ["legume", "courgette", "carotte", "poireau", "brocoli", "chou", "epinard", "poivron", "aubergine", "haricot", "potiron"],
    gemuse: ["legume", "courgette", "carotte", "poireau", "brocoli", "chou", "epinard", "poivron", "aubergine", "haricot", "potiron"],
    chocolat: ["chocolat", "cacao"], chocolate: ["chocolat", "cacao"], schokolade: ["chocolat", "cacao"], schokoladendessert: ["chocolat", "cacao"],
    fromage: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "chevre", "feta", "gruyere", "raclette", "reblochon", "cheddar", "ricotta"],
    cheese: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "chevre", "feta", "gruyere", "raclette", "reblochon", "cheddar", "ricotta"],
    cheesy: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "chevre", "feta", "gruyere", "raclette", "reblochon", "cheddar", "ricotta"],
    kase: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "chevre", "feta", "gruyere", "raclette", "reblochon", "cheddar", "ricotta"],
    fruit: ["fruit", "pomme", "poire", "fraise", "banane", "framboise", "mangue", "abricot", "peche", "cerise", "ananas", "citron", "orange"],
    obst: ["fruit", "pomme", "poire", "fraise", "banane", "framboise", "mangue", "abricot", "peche", "cerise", "ananas", "citron", "orange"],
    "pomme de terre": ["pomme de terre", "pommes de terre", "patate"], patate: ["pomme de terre", "pommes de terre", "patate"],
    potato: ["pomme de terre", "pommes de terre", "patate"], kartoffel: ["pomme de terre", "pommes de terre", "patate"],
    "patate douce": ["patate douce", "patates douces"], "sweet potato": ["patate douce", "patates douces"], susskartoffel: ["patate douce", "patates douces"],
    oeuf: ["oeuf"], egg: ["oeuf"], ei: ["oeuf"], eier: ["oeuf"],
    tomate: ["tomate"], tomato: ["tomate"],
    champignon: ["champignon"], mushroom: ["champignon"], pilz: ["champignon"], pilze: ["champignon"],
    boeuf: ["boeuf"], beef: ["boeuf"], rind: ["boeuf"], rindfleisch: ["boeuf"],
    porc: ["porc", "lardon", "jambon", "echine"], pork: ["porc", "lardon", "jambon", "echine"], schwein: ["porc", "lardon", "jambon", "echine"],
    agneau: ["agneau"], lamb: ["agneau"], lamm: ["agneau"],
    saumon: ["saumon"], salmon: ["saumon"], lachs: ["saumon"],
    crevette: ["crevette"], shrimp: ["crevette"], garnele: ["crevette"], garnelen: ["crevette"],
    carotte: ["carotte"], carrot: ["carotte"], karotte: ["carotte"], mohre: ["carotte"],
    oignon: ["oignon"], onion: ["oignon"], zwiebel: ["oignon"],
    ail: ["ail"], garlic: ["ail"], knoblauch: ["ail"],
    creme: ["creme"], cream: ["creme"], sahne: ["creme"],
    lentille: ["lentille"], lentil: ["lentille"], linse: ["lentille"], linsen: ["lentille"],
  };
  const CUISINES = {
    indien: ["Indien"], inde: ["Indien"], indian: ["Indien"], indisch: ["Indien"],
    italien: ["Italien"], italie: ["Italien"], italian: ["Italien"], italienisch: ["Italien"],
    chinois: ["Chinois"], chine: ["Chinois"], chinese: ["Chinois"], chinesisch: ["Chinois"],
    japonais: ["Japonais"], japon: ["Japonais"], japanese: ["Japonais"], japanisch: ["Japonais"],
    thai: ["Thaï"], thailandais: ["Thaï"], thailandisch: ["Thaï"], vietnamien: ["Vietnamien"], vietnamese: ["Vietnamien"],
    coreen: ["Coréen"], korean: ["Coréen"], koreanisch: ["Coréen"],
    mexicain: ["Mexicain"], mexican: ["Mexicain"], mexikanisch: ["Mexicain"],
    espagnol: ["Espagnol"], spanish: ["Espagnol"], spanisch: ["Espagnol"],
    grec: ["Grec"], greek: ["Grec"], griechisch: ["Grec"],
    turc: ["Turc"], turkish: ["Turc"], turkisch: ["Turc"],
    libanais: ["Libanais"], lebanese: ["Libanais"], libanesisch: ["Libanais"],
    arabe: ["Arabe", "Oriental", "Libanais"], oriental: ["Arabe", "Oriental", "Libanais", "Turc"],
    maghreb: ["Arabe", "Oriental"], marocain: ["Arabe", "Oriental"], moroccan: ["Arabe", "Oriental"],
    algerien: ["Arabe", "Oriental"], tunisien: ["Arabe", "Oriental"],
    asiatique: ["Chinois", "Thaï", "Japonais", "Vietnamien", "Coréen", "Asiatique"], asie: ["Chinois", "Thaï", "Japonais", "Vietnamien", "Coréen", "Asiatique"],
    asian: ["Chinois", "Thaï", "Japonais", "Vietnamien", "Coréen", "Asiatique"], asiatisch: ["Chinois", "Thaï", "Japonais", "Vietnamien", "Coréen", "Asiatique"],
    africain: ["Africain"], african: ["Africain"], afrikanisch: ["Africain"],
    americain: ["Américain"], american: ["Américain"], amerikanisch: ["Américain"],
    francais: ["Français"], french: ["Français"], franzosisch: ["Français"],
    allemand: ["Allemand"], german: ["Allemand"], deutsch: ["Allemand"],
  };
  const PLATS = {
    soupe: ["Soupes"], soup: ["Soupes"], suppe: ["Soupes"], veloute: ["Soupes"], potage: ["Soupes"],
    dessert: ["Desserts", "Gâteaux", "Biscuits"], schokoladendessert: ["Desserts", "Gâteaux"],
    gateau: ["Gâteaux"], cake: ["Gâteaux"], kuchen: ["Gâteaux"],
    entree: ["Entrées"], starter: ["Entrées"], vorspeise: ["Entrées"],
    apero: ["Apéritif", "Entrées"], aperitif: ["Apéritif", "Entrées"],
    accompagnement: ["Accompagnements"], side: ["Accompagnements"], beilage: ["Accompagnements"],
    pain: ["Pains"], bread: ["Pains"], brot: ["Pains"],
    brunch: ["Petit-déjeuner"], breakfast: ["Petit-déjeuner"], fruhstuck: ["Petit-déjeuner"],
    boisson: ["Boissons"], drink: ["Boissons"], getrank: ["Boissons"], smoothie: ["Boissons"], cocktail: ["Boissons"],
    sauce: ["Sauces et bases"], sose: ["Sauces et bases"],
    biscuit: ["Biscuits", "Gâteaux"], cookie: ["Biscuits", "Gâteaux"], keks: ["Biscuits", "Gâteaux"],
    quiche: ["Tartes et cakes salés"], bebe: ["Bébé"], baby: ["Bébé"], confiserie: ["Confiseries"], bonbon: ["Confiseries"],
    plat: ["Plats"], main: ["Plats"], hauptgericht: ["Plats"],
  };
  const MOODS = [
    [/\b(leger|legere|light|healthy|sain|saine|minceur|equilibre|equilibree|leicht|gesund|kalorienarm)\b/, "léger", (r) => r.kcal ? r.kcal <= 550 : !/creme|fromage|lardon|chocolat|beurre|frit/.test(r.kw) && r.plat !== "Gâteaux"],
    [/\b(tres rapide|express|super quick|sehr schnell)\b/, "très rapide (≤ 15 min)", (r) => r.minutes > 0 && r.minutes <= 15],
    [/\b(rapide|vite|presse|quick|fast|schnell)\b/, "rapide (≤ 30 min)", (r) => r.minutes > 0 && r.minutes <= 30],
    [/\b(epice\w*|piquant\w*|releve\w*|spicy|hot|scharf|wurzig)\b/, "épicé", (r) => /piment|curry|harissa|chili|gochujang|chipotle|epice|tandoori|masala|cayenne|jalapeno|sriracha/.test(r.kw)],
    [/\b(vege|veggie|vegetarien\w*|vegetarian|vegetarisch|sans viande)\b/, "végétarien", (r) => r.tagsN.includes("vegetarien") || r.tagsN.includes("vegan") || !/poulet|boeuf|porc|agneau|veau|dinde|jambon|lardon|saumon|thon|poisson|crevette|chorizo|saucisse|canard/.test(r.kw)],
    [/\b(vegan|vegetalien)\b/, "vegan", (r) => r.tagsN.includes("vegan")],
    [/\b(reconfort\w*|cocooning|hiver|chaud\w*|mijote\w*|comfort\w*|warm\w*|hearty|warmend\w*|deftig)\b/, "réconfortant", (r) => !/gaspacho|gazpacho|salmorejo|froid|glace|sorbet|smoothie|salade/.test(r.kw) && /gratin|soupe|veloute|ragout|mijote|puree|tajine|curry|risotto|chili|potee|blanquette|bourguignon|lasagne|hachis/.test(r.kw + " " + norm(r.plat))],
    [/\b(froid|frais|ete|fraicheur|fresh|cold|kalt|frisch)\b/, "frais", (r) => /salade|gaspacho|gazpacho|sorbet|glace|smoothie|tartare|carpaccio|taboule|salmorejo|tzatziki/.test(r.kw)],
    [/\b(enfant|enfants|gamin|petits?|kids?|children|kinder)\b/, "pour les enfants", (r) => r.difficulty <= 2 && !/piment|harissa|alcool|vin|rhum/.test(r.kw)],
    [/\b(facile|simple|debutant|easy|einfach)\b/, "facile", (r) => r.difficulty <= 1],
    [/\b(autonome|tout seul|sans effort|flemme|fait tout|fasse tout|robot fait|presque tout|hands[- ]?off|robot does all|vollautomatisch|mixtopf macht alles)\b/, "le robot fait presque tout", (r) => r.stops <= 2],
    [/\b(sucre|gourmand|gourmande|sweet|suss)\b/, "sucré", (r) => r.theme === "Sucré"],
    [/\b(sale|salee|savory|savoury|herzhaft)\b/, "salé", (r) => r.theme === "Salé"],
    [/\b(sans gluten|gluten[- ]?free|glutenfrei\w*)\b/, "sans gluten", (r) => r.tagsN.includes("sans gluten") || !/farine|pates|pain|semoule|boulgour|chapelure|biscuit|ble|orge|seigle/.test(r.kw)],
  ];
  const EXCL = {
    porc: ["porc", "lardon", "jambon", "chorizo", "bacon", "saucisse", "echine", "pancetta", "guanciale", "lard"],
    pork: ["porc", "lardon", "jambon", "chorizo", "bacon", "saucisse", "echine", "pancetta", "guanciale", "lard"],
    schwein: ["porc", "lardon", "jambon", "chorizo", "bacon", "saucisse", "echine", "pancetta", "guanciale", "lard"],
    viande: ["poulet", "boeuf", "porc", "agneau", "veau", "dinde", "jambon", "lardon", "chorizo", "saucisse", "canard"],
    meat: ["poulet", "boeuf", "porc", "agneau", "veau", "dinde", "jambon", "lardon", "chorizo", "saucisse", "canard"],
    fleisch: ["poulet", "boeuf", "porc", "agneau", "veau", "dinde", "jambon", "lardon", "chorizo", "saucisse", "canard"],
    lactose: ["lait", "creme", "beurre", "fromage", "yaourt", "mascarpone", "parmesan", "mozzarella"],
    dairy: ["lait", "creme", "beurre", "fromage", "yaourt", "mascarpone", "parmesan", "mozzarella"],
    laktose: ["lait", "creme", "beurre", "fromage", "yaourt", "mascarpone", "parmesan", "mozzarella"],
    lait: ["lait", "creme", "beurre", "fromage", "yaourt"], milk: ["lait", "creme", "beurre", "fromage", "yaourt"], milch: ["lait", "creme", "beurre", "fromage", "yaourt"],
    alcool: ["vin", "biere", "rhum", "cognac", "whisky", "liqueur", "porto", "calvados"], alcohol: ["vin", "biere", "rhum", "cognac", "whisky", "liqueur", "porto", "calvados"], alkohol: ["vin", "biere", "rhum", "cognac", "whisky", "liqueur", "porto", "calvados"],
    oeuf: ["oeuf", "jaune", "blanc d'oeuf"], oeufs: ["oeuf", "jaune"], egg: ["oeuf", "jaune"], eggs: ["oeuf", "jaune"], ei: ["oeuf", "jaune"], eier: ["oeuf", "jaune"],
    poisson: ["saumon", "thon", "cabillaud", "poisson", "colin", "crevette"], fish: ["saumon", "thon", "cabillaud", "poisson", "colin", "crevette"], fisch: ["saumon", "thon", "cabillaud", "poisson", "colin", "crevette"],
    arachide: ["arachide", "cacahuete"], cacahuete: ["arachide", "cacahuete"], peanut: ["arachide", "cacahuete"], peanuts: ["arachide", "cacahuete"], erdnuss: ["arachide", "cacahuete"],
    fromage: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "feta", "chevre"], cheese: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "feta", "chevre"], kase: ["fromage", "parmesan", "mozzarella", "emmental", "comte", "feta", "chevre"],
  };
  const WSTOP = new Set("je j veux voudrais voudrai aimerais aimerai envie de du des d la le les l et ou avec un une quelque chose truc trucs plat plats ce cet cette soir midi ce matin manger mange a au aux ai en pour me moi bien un peu tres faire fais cuisiner recette recettes idee idees qui quoi propose proposes stp please moins plus max maximum minutes minute min mn heure heures h personne personnes gens on nous il y que qu dans mon ma mes frigo reste restes j'ai jai robot fait tout toute faut svp genre style type i have want like would with and or for the a an something dish tonight today eat cook recipe recipes idea ideas less more under hour hours people person we you it in my fridge leftovers machine does all please kind und mit oder fur ein eine einen einem einer ich habe will mochte lust auf etwas gericht heute abend essen kochen rezept rezepte idee ideen unter weniger maximal stunde stunden minuten minute min fur leute person personen wir du es im kuhlschrank reste gerat macht alles bitte".split(" "));
  let vocab = null;
  function buildVocab(recipes) {
    const m = new Map();
    for (const r of recipes) for (const w of new Set(r.kw.split(/[^a-z0-9]+/))) if (w.length > 3) m.set(w, (m.get(w) || 0) + 1);
    return m;
  }
  // distance d'édition, inversion de deux lettres voisines comprise (« pouelt » → « poulet » = 1)
  function lev(a, b, max) {
    if (Math.abs(a.length - b.length) > max) return max + 1;
    let pp = null, prev = Array.from({ length: b.length + 1 }, (_, i) => i);
    for (let i = 1; i <= a.length; i++) {
      const cur = [i]; let best = i;
      for (let j = 1; j <= b.length; j++) {
        let v = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
        if (pp && i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) v = Math.min(v, pp[j - 2] + 1);
        cur[j] = v; best = Math.min(best, v);
      }
      if (best > max) return max + 1; pp = prev; prev = cur;
    }
    return prev[b.length];
  }
  function fix(w) {
    if (!vocab || vocab.has(w) || w.length < 5) return w;
    const max = w.length >= 8 ? 2 : 1;
    let best = w, bestD = max + 1, bestN = 0;
    for (const [v, n] of vocab) { const d = lev(w, v, max); if (d < bestD || (d === bestD && n > bestN)) { best = v; bestD = d; bestN = n; } }
    return bestD <= max ? best : w;
  }
  const sing = (w) => w.length > 3 ? w.replace(/(eaux|aux)$/, "al").replace(/s$|x$/, "") : w;

  function parse(text) {
    let t = " " + norm(text).replace(/[’']/g, " ").replace(/[^a-z0-9 \-]+/g, " ").replace(/\s+/g, " ") + " ";
    const understood = [], moods = [], excl = [], cuisines = [], plats = [];
    let maxMin = 0, people = 0;
    // durée
    t = t.replace(/ (?:en |in |moins de |under |less than |unter |max(?:imum)? |pas plus de )?(\d+) ?(min|minutes|mn|h|heures?|hours?|std)\b /g, (_, n, u) => { maxMin = Number(n) * (/^(h|st)/.test(u) ? 60 : 1); return " "; });
    // pour N personnes
    t = t.replace(/ (?:pour|for|fur) (\d+)(?: personnes?| gens| people| serv\w*| personen| pers)? /g, (_, n) => { people = Number(n); return " "; });
    // exclusions « sans … »
    t = t.replace(/ (?:sans|without|no|ohne) ([a-z\- ]+?)(?= et | and | und | ni | nor | avec | with | mit | mais |$)/g, (all, what) => {
      what = what.trim();
      if (/^gluten/.test(what)) return all;   // géré par les envies
      if (/^(viande|meat|fleisch)/.test(what)) return " vege ";
      for (const w of what.split(/ (?:ni|ou|and|or|und|oder) | /)) if (w && !WSTOP.has(w)) excl.push(w);
      return " ";
    });
    for (const [re, labelTxt, f] of MOODS) if (re.test(t)) { moods.push(f); understood.push(TL(labelTxt)); t = t.replace(re, " "); if (labelTxt.startsWith("très rapide")) t = t.replace(/\b(rapide|quick|schnell)\b/, " "); }
    // ingrédients en plusieurs mots
    const multi = [];
    for (const mw of MULTI) { const k = " " + mw + " "; if (t.includes(k)) { multi.push(mw.replace(/s\b/g, "")); t = t.split(k).join(" "); } }
    const words = t.split(" ").filter((w) => w.length > 1 && !WSTOP.has(w));
    const ings = multi.map((m) => ({ word: m, alts: SYN[m] || SYN[m.replace(/s$/, "")] || [m] }));
    for (let w of words) {
      if (/^\d+$/.test(w)) continue;
      const s = sing(w);
      if (CUISINES[w] || CUISINES[s]) { const cs = CUISINES[w] || CUISINES[s]; cuisines.push(...cs); understood.push(T("cuisine {0}", TL(cs[0]))); continue; }
      if (PLATS[w] || PLATS[s]) { const ps = PLATS[w] || PLATS[s]; plats.push(...ps); understood.push(TL(ps[0])); continue; }
      if (SYN[w]) { ings.push({ word: w, alts: SYN[w] }); continue; }   // « pâtes » ≠ « pâte filo »
      const f = fix(s);
      ings.push({ word: f, alts: SYN[f] || SYN[s] || [f], typo: f !== s ? w : null });
    }
    if (maxMin) understood.push(maxMin >= 60 && maxMin % 60 === 0 ? T("≤ {0} h", maxMin / 60) : T("≤ {0} min", maxMin));
    if (people) understood.push(T("pour {0}", people));
    for (const e of excl) understood.push(T("sans {0}", e));
    return { ings, excl, moods, cuisines, plats, maxMin, people, understood };
  }

  function wish(recipes, text) {
    if (!vocab || vocab.size === 0) vocab = buildVocab(recipes);
    const q = parse(text);
    const wantsBase = q.plats.some((p) => /Sauces|Boissons|Bases/.test(p)) || /sauce|boisson|smoothie|jus|cocktail|the |cafe/.test(norm(text));
    const out = [];
    for (const r of recipes) {
      if (!wantsBase && /Sauces|Bases|Boissons/.test(r.plat || "")) continue;
      // fiches « technique » (café moulu, chocolat fondu…) : 1 ou 2 ingrédients, pas des idées de repas
      if (!wantsBase && (r.keywords || "").split(" ").filter((w) => w.length > 2).length <= 3 && !q.ings.length) continue;
      if (q.cuisines.length && !q.cuisines.includes(r.cuisine)) continue;
      if (q.plats.length && !q.plats.includes(r.plat)) continue;
      if (q.maxMin && !(r.minutes > 0 && r.minutes <= q.maxMin)) continue;
      if (!q.moods.every((f) => f(r))) continue;
      if (q.excl.some((e) => (EXCL[e] || [sing(e)]).some((w) => r.kw.includes(w)))) continue;
      const has = [], missing = [];
      let score = 0;
      for (const g of q.ings) {
        const inTitle = g.alts.some((w) => r.tN.includes(w)), inKw = inTitle || g.alts.some((w) => r.kw.includes(w));
        (inKw ? has : missing).push(g.word);
        score += inTitle ? 4 : inKw ? 2 : 0;
      }
      if (q.ings.length && !has.length) continue;
      if (!missing.length && q.ings.length) score += 12;
      if (q.people && r.servings >= q.people) score += 2;
      if (!q.plats.length && (r.plat === "Plats" || (q.moods.length && r.plat === "Soupes"))) score += 1.5;   // sans précision : les vrais plats d'abord
      score += (r.image ? 1 : 0) + (r.stops <= 2 ? 1.5 : 0) + (r.favorite ? 3 : 0) + (r.source === "user" ? .5 : 0);
      out.push({ r, has, missing, score, full: !missing.length });
    }
    out.sort((a, b) => b.score - a.score || (a.r.minutes || 999) - (b.r.minutes || 999));
    const typos = q.ings.filter((g) => g.typo).map((g) => g.typo + " → " + g.word);
    return { parsed: q, typos, list: out, asked: q.ings.length };
  }

  // les schémas techniques de schemas.js remplacent les anciens dessins quand ils sont chargés
  const S2 = window.Schemas;
  window.Guide = { lev, describe, action, plain, stepIngredients, scene, subsFor, potsFor, POTS, wish, parse, norm,
    sceneSvg: S2 ? S2.sceneSvg : sceneSvg, observe: S2 ? S2.observe : observe };
})();
