/* Bae best bae cuisine — schémas des étapes : le vrai Monsieur Cuisine Connect en illustration (socle blanc laqué,
 * grand écran tactile en façade, bouton rotatif, bol inox en coupe avec poignée, couvercle + gobelet doseur,
 * lame 4 branches au fond, résistance chauffante sous le bol, fouet papillon, Varoma) + UN chiffre clé en gros.
 * Lisible d'un coup d'œil sur le téléphone et à 2 m sur le robot. Utilisé par guide.js et app.js (window.Schemas).
 *
 * Justesse : vapeur seulement si ça chauffe (≥ 90 °C), résistance éteinte sinon ; fouet ≤ vitesse 4 ; sens inverse
 * en couleur safran (flèche + point qui tourne dans l'autre sens + pastille sur l'écran) ; Turbo à froid ; Pétrir
 * alterne les deux sens.
 * Animations : CSS, transform/opacity uniquement, en pause hors écran (observe). Avec « réduire les animations »,
 * elles restent mais trois fois plus lentes et sans secousse : ce sont des explications, pas de la décoration. */
(function () {
  "use strict";
  const T = (k, ...a) => (window.I18n ? window.I18n.t(k, ...a) : k);
  const L = (x) => (window.I18n ? window.I18n.tl(x) : x);
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
  const clock = (sec) => Math.floor(sec / 60) + ":" + String(sec % 60).padStart(2, "0");
  const dur = (sec) => !sec ? "" : sec < 60 ? T("{0} s", sec) : sec % 60 ? T("{0} min {1}", Math.floor(sec / 60), sec % 60) : T("{0} min", sec / 60);
  const dec = (s) => (window.I18n && window.I18n.lang() === "en" ? s : s.replace(".", ","));
  const kg = (g) => g >= 1000 ? T("{0} kg", dec(String(Math.round(g / 10) / 100))) : T("{0} g", g);

  // palette DESIGN.md (+ teintes d'aliments)
  const C = { bg: "#0E0F10", text: "#F2EEE8", dim: "#A8A39B", accent: "#FF7A2F", copper: "#E0A070", heat: "#FF5A1F",
    water: "#5CC0E8", warn: "#F2B544", danger: "#E5484D", ok: "#5FB97A", food: "#D9A865", green: "#7FBF6A", red: "#D9583E",
    dough: "#EAD2A2", screen: "#0A0B0C", soap: "#7ED957" };
  const F = "Barlow,system-ui,-apple-system,Segoe UI,sans-serif", D = "Oswald,Barlow,system-ui,sans-serif";

  const CSS = `
.gscene{display:block;width:100%;height:auto;--k:1}
.gscene text{stroke:none;paint-order:normal}
.gscene .s-turn{transform-box:fill-box;transform-origin:center;animation:s-turn calc(var(--d,.6s)*var(--k)) ease-in-out infinite alternate}
.gscene .s-orbit{transform-box:fill-box;transform-origin:center;animation:s-spin calc(var(--d,1.2s)*var(--k)) linear infinite}
.gscene .s-rev{animation-direction:reverse}
.gscene .s-jit{transform-box:fill-box;transform-origin:center;animation:s-jit calc(.42s*var(--k)) ease-in-out infinite alternate}
.gscene .s-bub{transform-box:fill-box;animation:s-bub calc(2.2s*var(--k)) linear infinite;opacity:0}
.gscene .s-steam{transform-box:fill-box;animation:s-steam calc(3s*var(--k)) ease-out infinite;opacity:0}
.gscene .s-glow{animation:s-glow calc(1.8s*var(--k)) ease-in-out infinite alternate}
.gscene .s-drop{transform-box:fill-box;animation:s-drop calc(3.2s*var(--k)) cubic-bezier(.45,0,.75,.3) infinite;opacity:0}
.gscene .s-fall{transform-box:fill-box;animation:s-fall calc(.7s*var(--k)) linear infinite}
.gscene .s-squish{transform-box:fill-box;transform-origin:50% 100%;animation:s-squish calc(1.2s*var(--k)) cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .s-knife{transform-box:fill-box;transform-origin:100% 100%;animation:s-knife calc(.8s*var(--k)) cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .s-roll{transform-box:fill-box;animation:s-roll calc(var(--d,2.4s)*var(--k)) cubic-bezier(.77,0,.175,1) infinite alternate}
.gscene .s-sweep{transform-box:fill-box;transform-origin:center;animation:s-spin calc(6s*var(--k)) linear infinite}
.gscene .s-drift{transform-box:fill-box;animation:s-drift calc(4s*var(--k)) linear infinite;opacity:0}
.gscene .s-alt{animation:s-alt calc(2.4s*var(--k)) steps(1) infinite}
.gscene .s-alt2{animation:s-alt calc(2.4s*var(--k)) steps(1) calc(-1.2s*var(--k)) infinite}
.gscene .a1{animation-delay:calc(-.7s*var(--k))}.gscene .a2{animation-delay:calc(-1.4s*var(--k))}.gscene .a3{animation-delay:calc(-2.1s*var(--k))}
.gscene:not(.play) *{animation-play-state:paused!important}
@keyframes s-spin{to{transform:rotate(360deg)}}
@keyframes s-turn{from{transform:scaleX(1)}to{transform:scaleX(-1)}}
@keyframes s-alt{0%{opacity:1}50%{opacity:.12}}
@keyframes s-jit{from{transform:translate(-1px,1.5px) rotate(-8deg)}to{transform:translate(1px,-2px) rotate(8deg)}}
@keyframes s-bub{0%{transform:translateY(0) scale(.5);opacity:0}15%{opacity:.9}100%{transform:translateY(-26px) scale(1);opacity:0}}
@keyframes s-steam{0%{transform:translateY(4px);opacity:0}25%{opacity:.75}100%{transform:translateY(-22px);opacity:0}}
@keyframes s-glow{from{opacity:.45}to{opacity:1}}
@keyframes s-drop{0%{transform:translateY(-24px);opacity:0}15%{opacity:1}60%{transform:translateY(40px);opacity:1}72%,100%{transform:translateY(46px);opacity:0}}
@keyframes s-fall{from{transform:translateY(-6px)}to{transform:translateY(6px)}}
@keyframes s-squish{from{transform:scale(1.1,.88)}to{transform:scale(.94,1.06)}}
@keyframes s-knife{from{transform:rotate(-12deg)}to{transform:rotate(4deg)}}
@keyframes s-roll{from{transform:translateX(-14px)}to{transform:translateX(14px)}}
@keyframes s-drift{0%{transform:translateY(-8px);opacity:0}20%{opacity:.8}100%{transform:translateY(36px);opacity:0}}
.gscene.g3d{aspect-ratio:800/940;object-fit:cover;background:#151517}
.gfig{margin:0;width:100%;min-width:0;container-type:inline-size;background:#141517;border-radius:inherit;overflow:hidden}
.gfig-in{display:grid;grid-template-columns:minmax(0,.9fr) minmax(0,1fr);align-items:center}
.ginfo{display:flex;flex-direction:column;gap:6px;padding:14px 16px 14px 4px;min-width:0;font-family:Barlow,system-ui,sans-serif}
.ginfo .gt{font:500 15px/1.2 Oswald,Barlow,system-ui,sans-serif;letter-spacing:.06em;text-transform:uppercase}
.ginfo .gk{display:flex;align-items:center;gap:6px;color:#F2EEE8;min-width:0}
.ginfo .gk b{font:400 clamp(40px,13cqw,56px)/1 Oswald,Barlow,system-ui,sans-serif;font-variant-numeric:tabular-nums;white-space:nowrap;letter-spacing:.01em}
.ginfo .gk.w b{font:500 clamp(24px,8cqw,32px)/1.1 Barlow,system-ui,sans-serif;white-space:normal}
.ginfo .gk .gi{width:22px;height:22px;flex:none;opacity:.85}
.ginfo .gs{font-size:15px;line-height:1.3;color:#B4AFA7}
.ginfo .gb{display:flex;gap:6px;align-items:flex-start;font-size:14px;font-weight:500;line-height:1.3}
.ginfo .gb .gi{width:17px;height:17px;flex:none;margin-top:1px}
.ginfo .gl{font-size:15px;line-height:1.35;color:#E6E1DA}
.gi{width:20px;height:20px}
@container (max-width:340px){.ginfo{gap:5px;padding:12px 12px 12px 2px}.ginfo .gs{font-size:14px}.ginfo .gb{font-size:13px}}
@container (max-width:220px){.gfig-in{display:block}.ginfo{display:none}}
@media (prefers-reduced-motion:reduce){.gscene{--k:3}.gscene .s-jit,.gscene .s-knife,.gscene .s-fall{animation:none}.gscene .s-drop{animation-name:s-glow;opacity:1}}`;
  if (typeof document !== "undefined") {
    const old = document.getElementById("gscene-css");
    const st = old || document.createElement("style");
    st.id = "gscene-css"; st.textContent = CSS;
    if (!old) document.head.appendChild(st);
  }
  let io = null;
  function observe(root) {
    const els = (root || document).querySelectorAll(".gscene:not([data-o])");
    if (!("IntersectionObserver" in window)) { els.forEach((e) => e.classList.add("play")); return; }
    io = io || new IntersectionObserver((es) => es.forEach((e) => e.target.classList.toggle("play", e.isIntersecting)), { rootMargin: "60px" });
    els.forEach((e) => { e.dataset.o = "1"; io.observe(e); });
  }

  const t = (x, y, s, o) => `<text stroke="none" x="${x}" y="${y}" font-family="${o && o.font === "b" ? F : D}" font-size="${(o && o.size) || 12}" font-weight="${(o && o.w) || 500}" fill="${(o && o.fill) || C.text}" text-anchor="${(o && o.anchor) || "middle"}">${esc(s)}</text>`;

  // ---------------------------------------------------------------- décor commun (viewBox 0 -8 160 188)
  const VB = "0 -8 160 188";
  const stage = (id, extra) => `<defs>
      <radialGradient id="${id}spot" cx=".35" cy=".2" r=".8"><stop offset="0" stop-color="#2B2521"/><stop offset="1" stop-color="#121315"/></radialGradient>
      <linearGradient id="${id}top" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#3C4045"/><stop offset="1" stop-color="#1C1E21"/></linearGradient>
      <linearGradient id="${id}body" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#D6D3CD"/><stop offset=".3" stop-color="#FBFAF7"/><stop offset=".72" stop-color="#EDEBE6"/><stop offset="1" stop-color="#B9B5AE"/></linearGradient>
      <linearGradient id="${id}steel" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#737A82"/><stop offset=".2" stop-color="#C6CBD0"/><stop offset=".38" stop-color="#F5F7F9"/><stop offset=".6" stop-color="#A9AFB5"/><stop offset="1" stop-color="#666D75"/></linearGradient>
      ${extra || ""}
    </defs>
    <rect x="-20" y="-20" width="200" height="220" fill="url(#${id}spot)"/>
    <rect x="-20" y="166" width="200" height="30" fill="url(#${id}top)"/><path d="M-20 166.5 H180" stroke="#5A5F65" stroke-width="1"/>`;
  const shadow = (cx, rx) => `<ellipse cx="${cx}" cy="167" rx="${rx}" ry="3.5" fill="#000" opacity=".55"/>`;

  // ---------------------------------------------------------------- le robot
  // o : screen {txt,col}, rev, spin (durée d'un demi-tour, s), fast (disque flou), heat (bool), cold (pastille froid),
  //     lid "closed"|"open"|"varoma"|"off", inside (contenu), tool "blade"|"whisk", alt (pétrir : deux sens), top, noBowl, off
  const heaterDefs = (id) => `<radialGradient id="${id}heat" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="${C.heat}" stop-opacity=".8"/><stop offset="1" stop-color="${C.heat}" stop-opacity="0"/></radialGradient>
      <linearGradient id="${id}lid" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#F4F2EE"/><stop offset="1" stop-color="#C2BEB7"/></linearGradient>
      <clipPath id="${id}cut"><path d="M48 55 H112 L108.5 106 H51.5 Z"/></clipPath>`;
  function base(id, o) {
    const sc = o.screen || {};
    const icon = o.rev ? `<path d="M41 137.5 a4.5 4.5 0 1 0 4.5 -4.5 h-3" fill="none" stroke="${C.warn}" stroke-width="1.6" stroke-linecap="round"/><path d="M43.5 130.6 l-2.6 2.4 2.6 2.4" fill="none" stroke="${C.warn}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/>` : "";
    return `${shadow(80, 64)}
      <path d="M24 121 Q24 112 33 112 H127 Q136 112 136 121 L140 157 Q141 166 132 166 H28 Q19 166 20 157 Z" fill="url(#${id}body)"/>
      <path d="M28 113.2 H132" stroke="#FFF" stroke-opacity=".9" stroke-width="1.2"/>
      <rect x="30" y="121" width="82" height="36" rx="6" fill="${C.screen}"/>
      <path d="M34 124 H76 L64 154 H34 Z" fill="#FFF" opacity=".05"/>
      ${o.off ? "" : icon + (sc.txt ? t(o.rev ? 76 : 71, 145, sc.txt, /^[\d:+]/.test(sc.txt) ? { size: 16, w: 400, fill: sc.col || C.text } : { size: 12.5, w: 500, font: "b", fill: sc.col || C.text }) : "")}
      <circle cx="125" cy="139" r="8.5" fill="#CFCBC4"/><circle cx="125" cy="139" r="6.5" fill="#F3F1ED"/><path d="M125 134.5 V137.5" stroke="${o.off ? "#9C988F" : C.accent}" stroke-width="1.6" stroke-linecap="round"/>
      <rect x="30" y="164" width="12" height="3" rx="1" fill="#2A2C2F"/><rect x="118" y="164" width="12" height="3" rx="1" fill="#2A2C2F"/>`;
  }
  // lame 4 branches vue de face : la rotation autour de l'axe vertical se lit comme un aller-retour gauche/droite
  const blade = (o) => `<rect x="79.2" y="97" width="1.6" height="8" fill="#8C939A"/>
      <g class="${o.spin ? "s-turn" : ""}" style="--d:${o.spin || 1}s">
        <path d="M80 96.5 L62 91.5 Q61.5 93.5 63 94 Z M80 97.5 L98 102.5 Q98.5 100.5 97 100 Z" fill="#E3E7EA"/>
        <path d="M80 97.5 L66 102.5 Q66.8 104 68 103.6 Z M80 96.5 L94 91.5 Q93.2 90 92 90.4 Z" fill="#AEB5BB"/>
      </g><circle cx="80" cy="97" r="2.6" fill="#EEF0F2"/>`;
  // fouet papillon clipsé sur la lame : moyeu blanc + deux ailes à ressort
  const whiskTool = (o) => `<g class="${o.spin ? "s-turn" : ""}" style="--d:${o.spin || 1}s">
        <ellipse cx="66" cy="96" rx="11" ry="3.6" fill="none" stroke="#DDE2E6" stroke-width="2.2" stroke-dasharray="1.6 1.2"/>
        <ellipse cx="94" cy="96" rx="11" ry="3.6" fill="none" stroke="#DDE2E6" stroke-width="2.2" stroke-dasharray="1.6 1.2"/>
        <path d="M70 96 H90" stroke="#C9CED3" stroke-width="1.6"/></g>
      <path d="M75 97 Q75 90 80 89 Q85 90 85 97 Z" fill="#F4F2EE"/>`;
  // sens de rotation : anneau en perspective, flèche fixe à l'avant + point qui tourne (horaire vu du dessus = normal)
  function sens(o) {
    if (!o.spin || o.fast) return "";
    const col = o.rev ? C.warn : "#DCE6EE", head = o.rev ? "M84 104.4 l-5.2 -3 v6 Z" : "M76 104.4 l5.2 -3 v6 Z";
    return `<g opacity="${o.rev ? 1 : .8}"><ellipse cx="80" cy="97" rx="27" ry="7.4" fill="none" stroke="${col}" stroke-width="${o.rev ? 1.8 : 1.2}" stroke-dasharray="3 2.4"/>
      <path d="${head}" fill="${col}"/>
      <g transform="translate(80 97) scale(1 .27)"><g class="s-orbit${o.rev ? " s-rev" : ""}" style="--d:${Math.max(.9, (o.spin || 1) * 2.4)}s"><circle r="27" fill="none"/><circle cx="27" r="3.4" fill="${col}"/></g></g></g>`;
  }
  // pétrir : la lame part dans un sens puis dans l'autre
  const alternate = () => `<g class="s-alt"><ellipse cx="80" cy="97" rx="27" ry="7.4" fill="none" stroke="#DCE6EE" stroke-width="1.4" stroke-dasharray="3 2.4"/><path d="M76 104.4 l5.2 -3 v6 Z" fill="#DCE6EE"/></g>
      <g class="s-alt2"><ellipse cx="80" cy="97" rx="27" ry="7.4" fill="none" stroke="${C.warn}" stroke-width="1.6" stroke-dasharray="3 2.4"/><path d="M84 104.4 l-5.2 -3 v6 Z" fill="${C.warn}"/></g>`;
  function bowl(id, o) {
    const tool = o.tool === "whisk" ? blade({}) + whiskTool(o) : blade(o);
    const heater = `<path d="M55 111.2 H105" stroke="${o.heat ? C.heat : "#5B5D60"}" stroke-width="2.6" stroke-linecap="round" stroke-dasharray="5 1.8"/>`;
    return `${o.heat ? `<ellipse class="s-glow" cx="80" cy="106" rx="40" ry="11" fill="url(#${id}heat)"/>` : ""}
      <path d="M44 108 H116 L114 114 H46 Z" fill="#3A3D41"/>
      ${heater}
      <path d="M42 50 H118 L112.5 109 H47.5 Z" fill="url(#${id}steel)"/>
      <path d="M118 58 C140 57 141 66 139 82 C137.5 97 131 101 114 101" fill="none" stroke="#8F8B85" stroke-width="8.4" stroke-linecap="round"/>
      <path d="M118 58 C140 57 141 66 139 82 C137.5 97 131 101 114 101" fill="none" stroke="#ECEAE5" stroke-width="6" stroke-linecap="round"/>
      <g clip-path="url(#${id}cut)"><rect x="44" y="50" width="72" height="60" fill="#2C3035"/>${o.inside || ""}${tool}${o.alt ? alternate() : sens(o)}</g>
      <path d="M48 55 V55 L51.5 106 H108.5 L112 55" fill="none" stroke="#C3C8CD" stroke-width="1.6"/>
      <path d="M51.5 106.8 H108.5" stroke="#8E959C" stroke-width="2.4"/>
      ${o.heat ? "" : ""}
      <rect x="40" y="48" width="80" height="4.5" rx="2" fill="#D9DDE1"/>`;
  }
  const lidClosed = (id) => `<path d="M37 49 Q37 41.5 45 41 H115 Q123 41.5 123 49 Z" fill="url(#${id}lid)"/>
      <path d="M40 42.6 H120" stroke="#FFF" stroke-opacity=".8"/>
      <path d="M71.5 41.5 L72.5 31 H87.5 L88.5 41.5 Z" fill="#E9F1F5" fill-opacity=".8" stroke="#A9A6A0" stroke-width=".8"/>
      <path d="M71 31 H89" stroke="#A9A6A0" stroke-width="1.6" stroke-linecap="round"/>`;
  const lidOpen = (id) => `<g transform="rotate(26 132 36)"><path d="M88 34 Q88 27 95 26.5 H143 Q150 27 150 34 Z" fill="url(#${id}lid)"/>
      <path d="M110 27 L111 20 H127 L128 27 Z" fill="#E9F1F5" fill-opacity=".8" stroke="#A9A6A0" stroke-width=".8"/></g>`;
  // Varoma posé sur le couvercle : récipient + plateau + couvercle bombé (plastique blanc translucide)
  const varoma = (id, heat) => `${lidClosed(id)}
      <ellipse cx="58" cy="30" rx="9" ry="5" fill="${C.green}"/><ellipse cx="62" cy="26" rx="5" ry="3.4" fill="#5F9E4F"/>
      <ellipse cx="82" cy="31" rx="10" ry="4" fill="#E8894A"/><ellipse cx="104" cy="30" rx="9" ry="4.5" fill="#F0E6D2"/>
      <path d="M26 38 L22 18 H138 L134 38 Z" fill="#F2F0EB" fill-opacity=".45" stroke="#E6E3DD" stroke-width="1.4"/>
      <path d="M27 36 H133" stroke="#D2CEC7" stroke-width="2" stroke-dasharray="3 2"/><path d="M24 24.5 H136" stroke="#E6E3DD" stroke-width="1" stroke-dasharray="4 3"/>
      <path d="M20 18 Q20 7 34 6 H126 Q140 7 140 18 Z" fill="url(#${id}lid)"/><rect x="70" y="1" width="20" height="6" rx="3" fill="#C9C5BE"/>
      ${heat ? steam([46, 66, 94, 114], 4) : ""}`;

  function robot(id, o) {
    const lid = o.lid === "open" ? lidOpen(id) : o.lid === "varoma" ? varoma(id, o.heat) : o.lid === "off" ? "" : lidClosed(id);
    return `<g>${base(id, o)}${o.noBowl ? "" : bowl(id, o)}${o.noBowl ? "" : lid}${o.top || ""}</g>`;
  }

  // contenus
  const liquid = (color, y, op) => `<path d="M40 ${y} Q50 ${y - 2.5} 60 ${y} T80 ${y} T100 ${y} T120 ${y} V112 H40 Z" fill="${color}" opacity="${op || .9}"/>`;
  const PIECES = [[58, 92], [68, 86], [86, 90], [96, 84], [76, 80], [92, 98], [62, 99]];
  const pieces = (color, cls, dx, dy, n) => PIECES.slice(0, n || 7).map(([x, y], i) =>
    `<path class="${cls || ""} a${i % 3 + 1}" d="M${x + (dx || 0)} ${y + (dy || 0)} l6 -2 l2 5 l-5 2.5 z" fill="${color}"/>`).join("");
  const bubbles = (y, xs) => (xs || [60, 72, 88, 100]).map((x, i) => `<circle class="s-bub a${i % 3 + 1}" cx="${x}" cy="${y}" r="${2 + (i % 2)}" fill="none" stroke="#FFF" stroke-width="1"/>`).join("");
  const steam = (xs, y) => xs.map((x, i) => `<path class="s-steam a${i % 3 + 1}" d="M${x} ${y} q-5 -6 0 -12 q5 -6 0 -12" fill="none" stroke="#E8EEF3" stroke-width="2.2" stroke-linecap="round"/>`).join("");
  const capSteam = (temp) => temp >= 90 ? steam([76, 84], 30) : "";   // vapeur par le gobelet doseur, seulement si ça bout

  // ---------------------------------------------------------------- bloc d'information HTML (un seul chiffre clé)
  const IC = {
    temp: '<path d="M10 14.5V5a2 2 0 1 1 4 0v9.5a4 4 0 1 1-4 0z"/><path d="M12 9v7"/>',
    time: '<circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/>',
    speed: '<path d="M4.5 16a8 8 0 1 1 15 0"/><path d="M12 13l4-4"/>',
    rev: '<path d="M9 7H5V3"/><path d="M5.5 7A8 8 0 1 1 4 12"/>',
    scale: '<path d="M5 9h14l-1.5 10h-11z"/><path d="M9 9a3 3 0 0 1 6 0"/>',
    hand: '<path d="M8 12V6a1.5 1.5 0 0 1 3 0v5M11 11V4.5a1.5 1.5 0 0 1 3 0V11M14 11V6a1.5 1.5 0 0 1 3 0v7a6 6 0 0 1-6 6h-1a5 5 0 0 1-4.3-2.5L4 12.5a1.5 1.5 0 0 1 2.5-1.6L8 13"/>',
    warn: '<path d="M12 4l9 16H3z"/><path d="M12 10v4M12 17v.5"/>',
    cold: '<path d="M12 3v18M4.2 7.5l15.6 9M4.2 16.5l15.6-9"/>',
    plug: '<path d="M9 3v5M15 3v5M7 8h10v3a5 5 0 0 1-10 0z"/><path d="M12 16v5"/><path d="M4 4l16 16"/>',
    drop: '<path d="M12 3c3 4 6 7.5 6 11a6 6 0 0 1-12 0c0-3.5 3-7 6-11z"/>',
  };
  const ico = (k) => k && IC[k] ? '<svg class="gi" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">' + IC[k] + "</svg>" : "";
  let INFO = "";
  // p : { title, color, key, keyCol, keyIcon, word (clé en mots), sub, badges:[[texte, couleur, icône]], extra }
  function panel(p) {
    INFO = '<span class="gt" style="color:' + (p.color || C.accent) + '">' + esc(p.title) + "</span>" +
      (p.key ? '<span class="gk' + (p.word ? " w" : "") + '"' + (p.keyCol ? ' style="color:' + p.keyCol + '"' : "") + ">" + ico(p.keyIcon) + "<b>" + esc(p.key) + "</b></span>" : "") +
      (p.sub ? '<span class="gs">' + esc(p.sub) + "</span>" : "") +
      (p.badges || []).filter(Boolean).map(([txt, col, icon]) => '<span class="gb" style="color:' + (col || C.dim) + '">' + ico(icon) + "<span>" + esc(txt) + "</span></span>").join("") +
      (p.extra || "");
    return "";
  }
  const join = (...a) => a.filter(Boolean).join(" · ");
  const sp = (o) => o.speed && o.speed !== "T" && o.speed !== "P" ? T("vitesse {0}", o.speed) : "";
  const deg = (o) => o.temp ? o.temp + " °C" : "";
  const revBadge = (o) => o.rev ? [T("Sens inverse : remue sans couper"), C.warn, "rev"] : null;
  // hacher / mixer : c'est la vitesse qui fait le résultat (morceaux ou purée) et la durée qui le dose → les deux en grand
  const tv = (o) => join(dur(o.time), o.speed && o.speed !== "T" && o.speed !== "P" ? T("V{0}", o.speed) : "");
  const spinOf = (s) => !s ? 0 : s >= 7 ? .07 : s >= 4 ? .14 : s >= 2 ? .5 : .9;   // demi-tour, en secondes
  const labelsHtml = (l) => l && l.length ? '<span class="gl">' + l.slice(0, 4).map((x) => esc(L(x))).join(", ") + (l.length > 4 ? T(l.length > 5 ? " et {0} autres" : " et {0} autre", l.length - 4) : "") + "</span>" : "";

  // quelle image 3D pour quelle étape (le texte à côté donne les vrais chiffres)
  const R3D = ["add", "chop", "blend", "turbo", "stir", "simmer", "warm", "saute", "knead", "whisk", "steam", "wash"];
  function render3d(kind, o) {
    if (kind === "simmer" || kind === "warm") return kind === "warm" || o.temp < 60 ? "warm" : "simmer";
    if (kind === "stir" && !o.rev) return o.temp >= 60 ? "simmer" : o.temp > 0 ? "warm" : "chop";
    return R3D.includes(kind) ? kind : "";
  }
  let uid = 0;
  function sceneSvg(kind, info) {
    const i0 = info || {}, num = (v) => (Number.isFinite(+v) ? +v : 0);
    const o = Object.assign({}, i0, { temp: num(i0.temp), time: num(i0.time), oven: num(i0.oven), grams: num(i0.grams), pulses: num(i0.pulses),
      speed: i0.speed === "T" || i0.speed === "P" ? i0.speed : num(i0.speed), rev: !!i0.rev, wait: i0.wait ? String(i0.wait).replace(/[^0-9a-zA-ZäöüßÄÖÜ. ]/g, "") : "" });
    const id = "s" + (++uid);
    let s = "", defs = heaterDefs(id), robotScene = true;
    const tScreen = () => ({ txt: o.time ? clock(o.time) : "", col: C.text });
    const hScreen = () => ({ txt: o.temp ? o.temp + "°" : clock(o.time), col: o.temp ? C.accent : C.text });
    switch (kind) {
      case "add": {
        const l = o.labels || [], soap = l.some((x) => /vaisselle/i.test(x)), wet = soap || l.some((x) => /^(eau|lait|bouillon|cr[eè]me)/i.test(x));
        const fall = wet
          ? `<rect class="s-fall" x="77.5" y="-2" width="5" height="62" rx="2.5" fill="${C.water}" opacity=".75"/>` +
            (soap ? `<g class="s-drop a2"><path d="M96 10 c2.6 3.4 4.4 5.6 4.4 7.6 a4.4 4.4 0 0 1 -8.8 0 c0 -2 1.8 -4.2 4.4 -7.6z" fill="${C.soap}"/></g>` : "")
          : [0, 1, 2].map((i) => `<g class="s-drop a${i + 1}"><path d="M${70 + i * 10} 14 l6 -2 l3 6 l-6 3 z" fill="${[C.food, C.green, C.red][i]}"/><circle cx="${78 + i * 8}" cy="${20 + (i % 2) * 4}" r="3.2" fill="${[C.green, C.red, C.food][i]}"/></g>`).join("");
        s = robot(id, { lid: "open", heat: o.temp > 0, inside: liquid(wet ? "#BFE3F2" : C.food, wet ? 84 : 100, wet ? .85 : .9) + (soap ? bubbles(96) : ""),
          screen: o.grams ? { txt: "+" + kg(o.grams), col: C.water } : hScreen() }) + fall +
          panel({ title: T("Ajouter"), key: o.grams ? T("+ {0}", kg(o.grams)) : T("Ouvre, verse"), word: !o.grams, keyCol: o.grams ? C.water : null, keyIcon: o.grams ? "scale" : "",
            sub: o.grams ? T("la balance pèse pour toi") : T("puis referme : il repart seul"), extra: labelsHtml(l) });
        break;
      }
      case "chop":
        s = robot(id, { spin: spinOf(o.speed), fast: o.speed >= 7, inside: pieces(C.green, "s-jit") + pieces(C.food, "s-jit", 5, -4, 5), heat: o.temp > 0, screen: tScreen() }) +
          panel({ title: T("Hacher"), key: tv(o) || T("Quelques s"), word: !tv(o), keyIcon: "speed", sub: join(o.time ? "" : sp(o), T("petits morceaux")) });
        break;
      case "blend":
        s = robot(id, { spin: spinOf(o.speed), fast: o.speed >= 7, heat: o.temp > 0, inside: liquid(C.food, 76), screen: tScreen(), top: capSteam(o.temp) }) +
          panel({ title: T("Mixer"), key: tv(o), keyIcon: "speed", sub: join(o.time ? "" : sp(o), deg(o), T("bien lisse")) });
        break;
      case "stir":
        s = robot(id, { spin: spinOf(o.speed) || .9, rev: o.rev, heat: o.temp > 0, inside: liquid(C.food, 86) + pieces(C.red, "", 0, 0, 5), screen: tScreen() }) +
          panel({ title: o.rev ? T("Remuer") : T("Mélanger"), key: dur(o.time), keyIcon: "time", sub: join(sp(o), deg(o)), badges: [revBadge(o)] });
        break;
      case "whisk": {
        const over = o.speed > 4;
        s = robot(id, { spin: .5, tool: "whisk", heat: o.temp > 0, inside: liquid("#F4ECDC", 70) + bubbles(90, [62, 98]), screen: tScreen(), top: capSteam(o.temp) }) +
          panel({ title: T("Fouetter"), key: dur(o.time), keyIcon: "time", sub: join(sp(o), deg(o), T("fouet papillon sur la lame")),
            badges: [[over ? T("Trop vite : fouet à vitesse 4 maximum") : T("Fouet : vitesse 4 maximum"), over ? C.danger : C.dim, over ? "warn" : "speed"]] });
        break;
      }
      case "simmer": case "warm": {
        const warm = kind === "warm" || o.temp < 60;
        s = robot(id, { spin: spinOf(o.speed) || .9, rev: o.rev, heat: true, inside: liquid(warm ? "#EBD8B4" : "#D9813F", 78) + (o.temp >= 90 ? bubbles(102) : ""),
          screen: hScreen(), top: capSteam(o.temp) }) +
          panel({ title: kind === "warm" ? T("Tiédir") : o.temp >= 95 ? T("Mijoter") : T("Chauffer"), key: deg(o) || T("Chaud"), keyCol: C.accent, keyIcon: "temp",
            sub: join(dur(o.time), sp(o), o.temp >= 95 ? T("ça bout doucement") : ""), badges: [revBadge(o)] });
        break;
      }
      case "saute": {
        const tt = o.temp || 120;
        s = robot(id, { spin: spinOf(o.speed) || .9, rev: o.rev, heat: true, inside: `<path d="M40 100 H120 V112 H40 Z" fill="#7A4220"/>` + pieces("#D9954A", "s-jit", 0, 6),
          screen: { txt: tt + "°", col: C.accent }, top: steam([78, 86], 30) }) +
          panel({ title: o.speed ? T("Faire revenir") : T("Rissoler"), key: tt + " °C", keyCol: C.accent, keyIcon: "temp", sub: join(dur(o.time), T("dore sans brûler")), badges: [revBadge(o)] });
        break;
      }
      case "steam":
        s = robot(id, { heat: true, lid: "varoma", inside: liquid(C.water, 70, .8) + bubbles(100), screen: tScreen() }) +
          panel({ title: T("Vapeur"), color: C.water, key: dur(o.time) || T("Vapeur"), keyIcon: "time", sub: T("100 °C · Varoma posé sur le couvercle"), badges: [[T("Eau dans le bol (500 ml min.)"), C.water, "drop"]] });
        break;
      case "knead":
        s = robot(id, { spin: .7, alt: true, inside: `<ellipse class="s-squish" cx="80" cy="92" rx="22" ry="10" fill="${C.dough}"/><ellipse cx="74" cy="88" rx="7" ry="2.4" fill="#F6E6C4"/>`, screen: { txt: T("Pétrir"), col: C.text } }) +
          panel({ title: T("Pétrir"), key: dur(o.time) || T("2 min"), keyIcon: "time", sub: T("la lame alterne les deux sens"), badges: [[T("2 min maximum"), C.dim, "time"]] });
        break;
      case "turbo":
        s = robot(id, { spin: .05, fast: true, inside: pieces(C.green, "s-jit") + `<ellipse cx="80" cy="97" rx="22" ry="4" fill="#E3E7EA" opacity=".35"/>`, screen: { txt: T("Turbo"), col: C.text },
          top: `<g transform="translate(130 16)"><circle r="11" fill="#13232B"/><path d="M0 -7 V7 M-6 -3.5 L6 3.5 M-6 3.5 L6 -3.5" stroke="${C.water}" stroke-width="1.8" stroke-linecap="round"/></g>` }) +
          panel({ title: T("Turbo"), key: o.pulses ? T("{0} × 1 s", o.pulses) : T("1 s"), keyIcon: "speed", sub: T("par coup, lame à fond"), badges: [[T("À froid : moins de 60 °C"), C.water, "cold"]] });
        break;
      // ---- nettoyage du robot
      case "wash":   // programme dans le bol FERMÉ : eau tiède + goutte de liquide vaisselle, la lame tourne
        s = robot(id, { spin: spinOf(o.speed) || .5, heat: o.temp > 0, inside: liquid("#BFE3F2", 74, .85) +
            `<path d="M44 74 q6 -6 12 0 q6 -6 12 0 q6 -6 12 0 q6 -6 12 0 q6 -6 12 0 q6 -6 12 0 v4 H44Z" fill="#FFF" opacity=".75"/>` + bubbles(98, [58, 70, 90, 102]) +
            `<path d="M100 84 c2.4 3 4 5 4 6.8 a4 4 0 0 1 -8 0 c0 -1.8 1.6 -3.8 4 -6.8z" fill="${C.soap}"/>`, screen: tScreen() }) +
          panel({ title: T("Prélavage"), color: C.water, key: dur(o.time) || T("1 min"), keyIcon: "time", sub: join(deg(o), sp(o)),
            badges: [[T("Bol fermé : eau + 2 gouttes de liquide vaisselle"), C.water, "drop"]] });
        break;
      case "blade": case "rinse": {   // à l'évier : bol inox démonté, ou bloc lames tenu par le haut
        robotScene = false;
        const part = kind === "blade" ? "lame" : o.part || (o.warn ? "lame" : "bol");
        const sink = `${shadow(80, 70)}<path d="M8 116 H152 V166 H8 Z" fill="#3A3E43"/><path d="M16 120 H144 L138 162 H22 Z" fill="#1E2124"/><path d="M16 120 H144" stroke="#7E858D" stroke-width="2"/>
          <ellipse cx="80" cy="156" rx="8" ry="2.4" fill="#0C0D0E"/>
          <path d="M136 117 V44 Q136 26 118 26 H104 Q96 26 96 34 V40" fill="none" stroke="url(#${id}steel)" stroke-width="6" stroke-linecap="round"/>
          <rect x="128" y="108" width="16" height="9" rx="2" fill="#9EA5AC"/><path d="M144 98 h8" stroke="#9EA5AC" stroke-width="4" stroke-linecap="round"/>`;
        const water = (h) => `<rect class="s-fall" x="94" y="42" width="4" height="${h}" rx="2" fill="${C.water}" opacity=".7"/>`;
        const sponge = `<g class="s-roll" style="--d:1.6s"><rect x="40" y="104" width="26" height="16" rx="4" fill="#F2C94C"/><rect x="40" y="104" width="26" height="6" rx="3" fill="#4E9A5E"/></g>`;
        const steelBowl = (tr) => `<g transform="${tr}"><path d="M60 62 H112 L108 112 Q107 118 100 118 H72 Q65 118 64 112 Z" fill="url(#${id}steel)"/><path d="M58 60 H114" stroke="#E3E7EA" stroke-width="4" stroke-linecap="round"/>
          <path d="M112 68 C128 68 128 74 127 86 C126 98 121 100 109 100" fill="none" stroke="#ECEAE5" stroke-width="6" stroke-linecap="round"/></g>`;
        if (part === "vider") {
          s = sink + steelBowl("rotate(-38 86 90)") + `<path class="s-fall" d="M56 66 Q48 90 50 128" fill="none" stroke="${C.water}" stroke-width="5" stroke-linecap="round" opacity=".75"/>` +
            panel({ title: T("Vider le bol"), color: C.water, key: T("Débranché"), word: true, keyIcon: "plug", sub: T("sors le bol par sa poignée, vide l'eau dans l'évier") });
        } else if (part === "lame") {
          s = sink + water(34) +
            `<g transform="translate(84 98) scale(1.5)"><rect x="-5" y="2" width="10" height="13" rx="2" fill="#5B5F64"/><rect x="-11" y="12" width="22" height="6" rx="2.5" fill="#3B3F44"/><path d="M-11 15 H11" stroke="#9AA1A8" stroke-width="1"/>
              <path d="M0 -1 L-17 -5.5 Q-17.5 -3.5 -16 -3 Z M0 1 L17 5.5 Q17.5 3.5 16 3 Z" fill="#E3E7EA"/><path d="M0 1 L-12 5 Q-11.4 6.4 -10.4 6 Z M0 -1 L12 -5 Q11.4 -6.4 10.4 -6 Z" fill="#AEB5BB"/>
              <rect x="-2.6" y="-12" width="5.2" height="12" rx="2" fill="#C9CED3"/></g>
            <path d="M68 40 Q83 33 98 40 V58 Q83 64 68 58 Z" fill="#E8B48F"/><path d="M72 56 L79 79 M94 56 L89 79" stroke="#E8B48F" stroke-width="7" stroke-linecap="round"/>
            <rect x="66" y="22" width="34" height="18" rx="4" fill="#3A5A7A"/>
            <path d="M40 54 l9 15 h-18 z" fill="${C.danger}"/><path d="M40 59 v5 M40 66.6 v.6" stroke="#FFF" stroke-width="1.8" stroke-linecap="round"/>
            <g class="s-roll" style="--d:1.4s"><path d="M22 128 L50 108" stroke="#6B4A2E" stroke-width="4" stroke-linecap="round"/><rect x="46" y="100" width="16" height="9" rx="3" fill="#4E9A5E" transform="rotate(-36 54 104)"/></g>` +
            panel({ title: T("Bloc lames"), color: C.water, key: T("Par le haut"), word: true, keyCol: C.warn, keyIcon: "hand", sub: T("brosse sous l'eau chaude, doigts loin des lames"),
              badges: [[o.warn ? T(o.warn) : T("Lames très coupantes"), C.danger, "warn"]] });
        } else {
          s = sink + water(46) + steelBowl("translate(-10 26) rotate(-14 86 90)") + sponge +
            panel({ title: T("Laver les pièces"), color: C.water, key: T("Eau chaude"), word: true, keyCol: C.water, keyIcon: "drop", sub: T("éponge douce, jamais de grattoir"),
              badges: [[T("Bol, lame, couvercle, gobelet, fouet, Varoma"), C.dim, ""]] });
        }
        break;
      }
      case "wipe":   // socle : chiffon à peine humide, robot débranché, jamais sous l'eau
        s = robot(id, { noBowl: true, off: true }) +
          `<path d="M44 106 Q44 112 50 112 H110 Q116 112 116 106 Z" fill="#B7B3AC"/><ellipse cx="80" cy="107" rx="34" ry="4" fill="#8F8B85"/>
          <path d="M136 150 C150 150 150 132 146 120 C144 112 140 100 132 96" fill="none" stroke="#3A3D41" stroke-width="2.4"/>
          <rect x="124" y="88" width="14" height="10" rx="2" fill="#E6E3DD" transform="rotate(-20 131 93)"/><path d="M122 86 l-4 -2 M126 84 l-3 -3" stroke="#9C988F" stroke-width="1.6" stroke-linecap="round"/>
          <rect x="140" y="56" width="16" height="22" rx="3" fill="#E6E3DD"/><circle cx="145" cy="67" r="1.4" fill="#5B5D60"/><circle cx="151" cy="67" r="1.4" fill="#5B5D60"/>
          <path d="M126 70 l10 10 M136 70 l-10 10" stroke="${C.danger}" stroke-width="2.2" stroke-linecap="round"/>
          <g class="s-roll" style="--d:1.8s"><path d="M34 112 q16 -6 32 0 l2 11 q-17 5 -34 0 z" fill="#3FA7C9"/><path d="M38 116 q13 -3 26 0 M37 120 q14 -3 28 0" stroke="#9AD8EE" stroke-width="1" fill="none"/></g>
          <g transform="translate(24 26)"><circle r="13" fill="#2A1416"/><path d="M0 -8 c3 4 5 6.4 5 8.6 a5 5 0 0 1 -10 0 c0 -2.2 2 -4.6 5 -8.6z" fill="${C.water}"/><path d="M-9 9 L9 -9" stroke="${C.danger}" stroke-width="2.6" stroke-linecap="round"/></g>` +
          panel({ title: T("Essuyer le socle"), color: C.water, key: T("Chiffon humide"), word: true, keyIcon: "hand", sub: T("robot débranché, écran compris"),
            badges: [[T("Jamais sous l'eau ni au lave-vaisselle"), C.danger, "warn"]] });
        break;
      // ---- hors du robot
      case "oven": {
        robotScene = false;
        const tt = o.oven ? o.oven + "°" : "";
        s = shadow(80, 70) + `<rect x="14" y="22" width="132" height="144" rx="6" fill="#2A2D31"/><rect x="14" y="22" width="132" height="24" rx="6" fill="#3A3D42"/>
          <rect x="22" y="28" width="46" height="13" rx="2" fill="${C.screen}"/>${tt ? t(45, 38.5, tt, { size: 11, fill: C.accent }) : ""}
          <circle cx="116" cy="34" r="6" fill="#C9C6C0"/><circle cx="134" cy="34" r="6" fill="#C9C6C0"/><path d="M116 29.5 v3 M134 29.5 v3" stroke="#2A2D31" stroke-width="1.6"/>
          <rect x="24" y="52" width="112" height="7" rx="3.5" fill="#9EA5AC"/>
          <rect x="24" y="66" width="112" height="88" rx="5" fill="#120C08"/><path d="M32 72 H128" stroke="${C.heat}" stroke-width="2.4" stroke-dasharray="7 3" class="s-glow"/>
          <rect class="s-glow" x="26" y="68" width="108" height="84" rx="4" fill="${C.heat}" opacity=".2"/>
          <path d="M30 132 H130" stroke="#5B5F64" stroke-width="1.6"/><path d="M46 132 H114 L109 142 H51 Z" fill="#6A4430"/><path d="M50 132 Q80 110 110 132 Z" fill="${C.food}"/>
          <path d="M40 80 L60 70" stroke="#FFF" stroke-opacity=".06" stroke-width="10"/>` +
          panel({ title: T("Au four"), key: o.oven ? o.oven + " °C" : T("Four chaud"), word: !o.oven, keyCol: C.accent, keyIcon: "temp", sub: T("four préchauffé"),
            badges: [o.wait ? [T("Lance un minuteur de {0}", o.wait), C.dim, "time"] : null] });
        break;
      }
      case "pan":
        robotScene = false;
        s = shadow(80, 70) + `<rect x="10" y="150" width="140" height="16" rx="3" fill="#18191B"/><ellipse cx="72" cy="150" rx="46" ry="5" fill="#2A1A14"/>
          <ellipse class="s-glow" cx="72" cy="150" rx="40" ry="4" fill="none" stroke="${C.heat}" stroke-width="2.4"/>
          <path d="M22 122 H122 L116 142 Q114 147 106 147 H38 Q30 147 28 142 Z" fill="#2E3034"/><ellipse cx="72" cy="122" rx="50" ry="8" fill="#43464B"/>
          <ellipse cx="72" cy="122" rx="40" ry="5.5" fill="${C.food}"/><circle cx="58" cy="121" r="3" fill="${C.green}"/><circle cx="84" cy="122" r="3" fill="${C.red}"/>
          <path d="M121 125 L156 112" stroke="#1A1B1D" stroke-width="7" stroke-linecap="round"/>` + steam([56, 72, 88], 112) +
          panel({ title: T("À la poêle"), key: T("Feu moyen"), word: true, keyIcon: "temp", keyCol: C.accent, sub: join(o.wait, T("hors du robot")) });
        break;
      case "fridge":
        robotScene = false;
        s = shadow(80, 46) + `<rect x="38" y="4" width="84" height="162" rx="8" fill="#E2E0DB"/><rect x="38" y="4" width="10" height="162" rx="5" fill="#C9C6C0"/>
          <path d="M38 62 H122" stroke="#A9A6A0" stroke-width="1.6"/><rect x="110" y="20" width="5" height="30" rx="2" fill="#9C9993"/><rect x="110" y="74" width="5" height="44" rx="2" fill="#9C9993"/>` +
          [26, 136, 30, 132].map((x, i) => `<g transform="translate(${x} ${30 + (i % 2) * 36})"><g class="s-drift a${i % 3 + 1}"><path d="M0 -6 V6 M-5.2 -3 L5.2 3 M-5.2 3 L5.2 -3" stroke="${C.water}" stroke-width="1.6" stroke-linecap="round"/></g></g>`).join("") +
          panel({ title: T("Au frais"), color: C.water, key: o.wait || "4 °C", keyCol: C.water, keyIcon: o.wait ? "time" : "cold", sub: T("au réfrigérateur") });
        break;
      case "wait":
        robotScene = false;
        s = `<circle cx="80" cy="92" r="54" fill="#1F2225" stroke="#3A3F45" stroke-width="3"/>
          <path d="${Array.from({ length: 12 }, (_, i) => { const a = i * Math.PI / 6, r1 = i % 3 ? 47 : 43; return "M" + (80 + 51 * Math.sin(a)).toFixed(1) + " " + (92 - 51 * Math.cos(a)).toFixed(1) + " L" + (80 + r1 * Math.sin(a)).toFixed(1) + " " + (92 - r1 * Math.cos(a)).toFixed(1); }).join(" ")}" stroke="${C.dim}" stroke-width="2"/>
          <g class="s-sweep"><path d="M80 92 V46" stroke="${C.accent}" stroke-width="2.6" stroke-linecap="round"/><path d="M80 92 V138" stroke="none"/></g><circle cx="80" cy="92" r="4" fill="${C.accent}"/>` +
          panel({ title: T("Repos"), key: o.wait || T("Patiente"), word: !o.wait, keyIcon: "time", sub: o.wait ? T("lance un minuteur") : T("le temps indiqué") });
        break;
      case "serve":
        robotScene = false;
        s = shadow(80, 72) + `<ellipse cx="80" cy="140" rx="70" ry="18" fill="#E9E7E2"/><ellipse cx="80" cy="136" rx="50" ry="12" fill="#F6F5F2"/><ellipse cx="80" cy="133" rx="36" ry="8.5" fill="${C.food}"/>
          <circle cx="68" cy="130" r="3.5" fill="${C.green}"/><circle cx="90" cy="133" r="3" fill="${C.green}"/><circle cx="80" cy="128" r="2.6" fill="${C.red}"/>
          <path d="M150 112 V160 M146 112 V124 Q150 128 154 124 V112" stroke="#C9CED3" stroke-width="2.4" fill="none" stroke-linecap="round"/>` +
          panel({ title: T("Servir"), color: C.ok, key: T("À table !"), word: true, sub: T("goûte et ajuste le sel") });
        break;
      case "knife":
        robotScene = false;
        s = shadow(80, 72) + `<rect x="8" y="140" width="144" height="16" rx="4" fill="#8A5A34"/><rect x="8" y="140" width="144" height="4" rx="2" fill="#A87244"/>
          <g class="s-knife"><path d="M40 136 L116 104 L122 112 L48 140 Z" fill="#DADDE0"/><path d="M40 136 L116 104" stroke="#FFF" stroke-opacity=".6"/><path d="M118 104 L148 92" stroke="#1A1B1D" stroke-width="7" stroke-linecap="round"/></g>` +
          [58, 72, 86, 100].map((x) => `<rect x="${x}" y="131" width="11" height="9" rx="2" fill="${C.green}"/>`).join("") +
          panel({ title: T("Préparer"), color: C.dim, key: T("Couper"), word: true, keyIcon: "hand", sub: T("planche et couteau, doigts repliés"), extra: labelsHtml(o.labels) });
        break;
      case "shape":
        robotScene = false;
        s = shadow(80, 72) + `<rect x="4" y="146" width="152" height="12" rx="3" fill="#8A5A34"/><ellipse cx="80" cy="142" rx="60" ry="6" fill="${C.dough}"/>
          <g class="s-roll"><rect x="30" y="122" width="100" height="16" rx="8" fill="#B07A48"/><rect x="12" y="126" width="20" height="8" rx="4" fill="#8A5A34"/><rect x="128" y="126" width="20" height="8" rx="4" fill="#8A5A34"/></g>` +
          panel({ title: T("Façonner"), color: C.dim, key: T("À la main"), word: true, keyIcon: "hand", sub: T("étaler, rouler, former") });
        break;
      default:
        robotScene = false;
        if (o.part === "remonter") {   // remettre le bloc lames et le verrouiller
          s = shadow(80, 50) + `<path d="M36 70 H124 L118 150 H42 Z" fill="url(#${id}steel)"/><ellipse cx="80" cy="150" rx="38" ry="6" fill="#3A3D41"/>
            <rect x="74" y="140" width="12" height="18" rx="2" fill="#5B5F64"/><path d="M58 164 a22 8 0 0 0 44 0" fill="none" stroke="${C.ok}" stroke-width="2.4" stroke-linecap="round"/><path d="M102 164 l-5 -4 M102 164 l-6 2" stroke="${C.ok}" stroke-width="2.4" stroke-linecap="round"/>` +
            panel({ title: T("Remonter"), color: C.ok, key: T("Verrouillé"), word: true, keyCol: C.ok, sub: T("sans le bloc lames, le robot refuse de démarrer") });
          break;
        }
        s = shadow(80, 62) + `<g class="s-roll" style="--d:3s"><path d="M96 60 L74 132" stroke="#B07A48" stroke-width="5" stroke-linecap="round"/><ellipse cx="72" cy="136" rx="7" ry="4.5" fill="#B07A48" transform="rotate(-18 72 136)"/></g>
          <path d="M20 122 H140 Q134 164 80 164 Q26 164 20 122 Z" fill="#DAD8D3"/><path d="M20 122 H140" stroke="#F4F2EE" stroke-width="3" stroke-linecap="round"/>
          <ellipse cx="80" cy="125" rx="56" ry="5" fill="${C.food}" opacity=".85"/>` +
          panel({ title: T("À toi"), color: C.dim, key: T("À la main"), word: true, keyIcon: "hand", sub: T("suis le texte de l'étape") });
    }
    // étapes au robot : rendu 3D réaliste du Monsieur Cuisine (Toque-outils/rendu3d) à la place du dessin
    const r3 = robotScene ? render3d(kind, o) : "";
    const art = r3 ? `<img class="gscene g3d" src="img3d/${r3}.webp" alt="" loading="lazy" decoding="async" width="800" height="940">`
      : `<svg class="gscene" viewBox="${VB}" xmlns="http://www.w3.org/2000/svg" aria-hidden="true" data-k="${esc(kind)}">${stage(id, defs)}${s}</svg>`;
    const cap = INFO; INFO = "";
    return `<figure class="gfig"><div class="gfig-in">${art}<figcaption class="ginfo">${cap}</figcaption></div></figure>`;
  }

  window.Schemas = { sceneSvg, observe, render3d };
})();
