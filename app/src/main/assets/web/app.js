/* Toque — appli web servie par le robot sur le réseau de la maison.
 * Aucune bibliothèque : pages construites en JS, état du robot lu toutes les secondes (/api/state).
 * L'API est décrite dans docs/API-WEB.md. */
(function () {
  "use strict";

  // ------------------------------------------------------------------ outils
  const T = (k, ...a) => (window.I18n ? window.I18n.t(k, ...a) : k);
  const TL = (x) => (window.I18n ? window.I18n.tl(x) : x);
  const LOC = () => (window.I18n ? window.I18n.locale() : "fr-FR");
  const dec = (s) => (window.I18n && window.I18n.lang() === "en" ? s : s.replace(".", ","));
  const $ = (sel, root) => (root || document).querySelector(sel);
  const view = $("#view");
  const sheet = $("#sheet");
  const toastEl = $("#toast");

  function h(tag, attrs, ...kids) {
    const el = document.createElement(tag);
    if (attrs) for (const k in attrs) {
      const v = attrs[k];
      if (v == null || v === false) continue;
      if (k === "class") el.className = v;
      else if (k === "html") el.innerHTML = v;
      else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
      else if (k === "style" && typeof v === "object") Object.assign(el.style, v);
      else el.setAttribute(k, v === true ? "" : v);
    }
    for (const kid of kids.flat()) if (kid != null && kid !== false) el.append(kid.nodeType ? kid : String(kid));
    return el;
  }
  // retour : page précédente si on vient de l'appli, sinon la page parente
  const backBtn = (parent) => h("button", { class: "icon-btn back", "aria-label": T("Retour"), onclick: () => { if (S.navCount > 0) history.back(); else location.hash = parent; } }, svg(ICON.back));
  // remplir un élément : listes dépliées, valeurs vides (null, false) ignorées — replaceChildren écrirait « null »
  // ajouter à la suite : mêmes règles (append écrirait « null » pour une valeur vide)
  const addTo = (el, ...kids) => el.append(...kids.flat(Infinity).filter((k) => k != null && k !== false).map((k) => (k.nodeType ? k : String(k))));
  const fillEl = (el, ...kids) => el.replaceChildren(...kids.flat(Infinity).filter((k) => k != null && k !== false).map((k) => (k.nodeType ? k : String(k))));
  const svg = (d) => { const s = document.createElementNS("http://www.w3.org/2000/svg", "svg"); s.setAttribute("viewBox", "0 0 24 24"); s.setAttribute("aria-hidden", "true"); s.innerHTML = d; return s; };
  const ICON = {
    back: '<path d="M15 5l-7 7 7 7"/>',
    power: '<path d="M12 2v10"/><path d="M18.4 6.6a9 9 0 1 1-12.77.04"/>',
    search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/>',
    heart: '<path d="M12 20s-7-4.4-7-9.6A4 4 0 0 1 12 8a4 4 0 0 1 7 2.4C19 15.6 12 20 12 20z"/>',
    heartFull: '<path fill="currentColor" d="M12 20s-7-4.4-7-9.6A4 4 0 0 1 12 8a4 4 0 0 1 7 2.4C19 15.6 12 20 12 20z"/>',
    pot: '<path d="M4 11h16a8 8 0 0 1-16 0z"/><path d="M8 7c0-2 2-2 2-4M13 7c0-2 2-2 2-4"/>',
    cake: '<path d="M5 12h14l-1.5 8h-11z"/><path d="M7 12a5 5 0 0 1 10 0"/><path d="M12 4v3"/>',
    clock: '<circle cx="12" cy="13" r="8"/><path d="M12 9v4l2.5 2M9 2h6"/>',
    star: '<path d="M12 3l2.5 5 5.5.8-4 3.9.9 5.5L12 15.6 7.1 18.2 8 12.7 4 8.8 9.5 8z"/>',
    play: '<path fill="currentColor" stroke="none" d="M8 5.5v13a1 1 0 0 0 1.5.9l10.5-6.5a1 1 0 0 0 0-1.8L9.5 4.6A1 1 0 0 0 8 5.5z"/>',
    pause: '<path d="M8 5v14M16 5v14"/>',
    stop: '<rect x="6" y="6" width="12" height="12" rx="2"/>',
    check: '<path d="M5 12l5 5L20 7"/>',
    auto: '<path d="M12 3v3M12 18v3M3 12h3M18 12h3"/><circle cx="12" cy="12" r="5"/>',
    globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.5 3.8 5.5 3.8 9s-1.3 6.5-3.8 9c-2.5-2.5-3.8-5.5-3.8-9S9.5 5.5 12 3z"/>',
    rev: '<path d="M9 7H5V3"/><path d="M5.5 7A8 8 0 1 1 4 12"/>',
    whisk: '<path d="M12 13v8"/><path d="M12 13C7 11 7 3 12 3s5 8 0 10z"/><path d="M12 13c-2-2-2-8 0-10M12 13c2-2 2-8 0-10"/>',
    sort: '<path d="M7 4v16M3.5 16.5 7 20l3.5-3.5M17 20V4M13.5 7.5 17 4l3.5 3.5"/>',
    sliders: '<path d="M4 7h10M18 7h2M4 17h4M12 17h8"/><circle cx="16" cy="7" r="2"/><circle cx="10" cy="17" r="2"/>',
    dice: '<rect x="4" y="4" width="16" height="16" rx="4"/><circle cx="9" cy="9" r="1.2" fill="currentColor"/><circle cx="15" cy="15" r="1.2" fill="currentColor"/><circle cx="15" cy="9" r="1.2" fill="currentColor"/><circle cx="9" cy="15" r="1.2" fill="currentColor"/>',
    x: '<path d="M6 6l12 12M18 6L6 18"/>',
    users: '<circle cx="9" cy="8" r="3.5"/><path d="M2.5 20a6.5 6.5 0 0 1 13 0"/><path d="M16 4.6a3.5 3.5 0 0 1 0 6.8M18 14a6.5 6.5 0 0 1 3.5 6"/>',
    gauge: '<path d="M4 18a8 8 0 1 1 16 0"/><path d="M12 18l4-6"/>',
    arrow: '<path d="M9 5l7 7-7 7"/>',
    spark: '<path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z"/><path d="M19 16l.7 2 2 .7-2 .7-.7 2-.7-2-2-.7 2-.7z"/>',
    swap: '<path d="M7 7h11l-3-3M17 17H6l3 3"/>',
    shield: '<path d="M12 3l7 3v6c0 4.5-3 7.5-7 9-4-1.5-7-4.5-7-9V6z"/><path d="M9 12l2 2 4-4"/>',
    lock: '<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
    unlock: '<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 7.5-2"/>',
    cart: '<path d="M3 4h2l2.4 11h10.2L20 7H6.2"/><circle cx="9" cy="19" r="1.5"/><circle cx="17" cy="19" r="1.5"/>',
    euro: '<path d="M17 6.5A6 6 0 1 0 17 17.5M5 10h9M5 14h9"/>',
    speaker: '<path d="M4 10v4h4l5 4V6L8 10z"/><path d="M16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11"/>',
    mic: '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    fridge: '<rect x="6" y="3" width="12" height="18" rx="2"/><path d="M6 10h12M9 6v2M9 13v3"/>',
    gear: '<circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"/>',
    heartbeat: '<path d="M3 12h4l2-5 4 10 2-5h6"/>',
    steps: '<path d="M4 6h3M4 12h3M4 18h3M10 6h10M10 12h10M10 18h10"/>',
    next: '<path d="M5 12h14M13 6l6 6-6 6"/>',
    prev: '<path d="M19 12H5M11 6l-6 6 6 6"/>',
  };
  const norm = (s) => (s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/œ/g, "oe");
  const clock = (ms) => { const s = Math.max(0, Math.round(ms / 1000)); const m = Math.floor(s / 60); return m + ":" + String(s % 60).padStart(2, "0"); };
  const minutes = (m) => !m ? "" : m < 60 ? T("{0} min", m) : m % 60 ? T("{0} h {1}", Math.floor(m / 60), String(m % 60).padStart(2, "0")) : T("{0} h", Math.floor(m / 60));
  const plural = (n, w) => n + " " + w + (n > 1 ? "s" : "");
  const store = {
    get(k) { try { return localStorage.getItem("toque." + k); } catch (_) { return null; } },
    set(k, v) { try { if (v == null) localStorage.removeItem("toque." + k); else localStorage.setItem("toque." + k, v); } catch (_) {} },
  };

  // message bref : monte de 8 px en fondu (200 ms), repart plus vite qu'il n'est venu (150 ms) ; minuterie en pause
  // quand l'appli passe en arrière-plan, pour ne pas rater un message
  const motionOK = () => !matchMedia("(prefers-reduced-motion: reduce)").matches;
  function toast(msg) {
    const wasHidden = toastEl.hidden;
    toastEl.textContent = msg; toastEl.hidden = false;
    if (wasHidden && toastEl.animate && motionOK()) toastEl.animate([{ opacity: 0, transform: "translate(-50%, 8px)" }, { opacity: 1, transform: "translate(-50%, 0)" }], { duration: 200, easing: "cubic-bezier(.23,1,.32,1)" });
    clearTimeout(toast.t); toast.left = 3200; armToast();
  }
  function armToast() {
    clearTimeout(toast.t); toast.since = Date.now();
    toast.t = setTimeout(() => {
      const a = toastEl.animate && motionOK() ? toastEl.animate([{ opacity: 1 }, { opacity: 0, transform: "translate(-50%, 4px)" }], { duration: 150, easing: "ease-out" }) : null;
      if (a) a.onfinish = () => (toastEl.hidden = true); else toastEl.hidden = true;
    }, toast.left);
  }
  document.addEventListener("visibilitychange", () => {
    if (toastEl.hidden || !toast.left) return;
    if (document.hidden) { clearTimeout(toast.t); toast.left = Math.max(800, toast.left - (Date.now() - toast.since)); } else armToast();
  });

  // ------------------------------------------------------------------ photos et vignettes
  const PALETTE = { "Français": ["#b0603a", "#2a1610"], "Arabe": ["#c9a227", "#5b3d0c"], "Oriental": ["#c98a27", "#5b2d0c"], "Chinois": ["#c4473c", "#4d1714"],
    "Thaï": ["#5f9a3a", "#1f3a16"], "Indien": ["#e0892b", "#7a3410"], "Italien": ["#3f8a52", "#7a2a1e"], "Vietnamien": ["#8a6a3a", "#2a1a12"],
    "Mexicain": ["#d0612e", "#3e6a2a"], "Espagnol": ["#d06a2a", "#7a1a10"], "Américain": ["#3a5a9a", "#8a2030"], "Asiatique": ["#8a5ab3", "#2b1c40"],
    "Japonais": ["#d04a5a", "#3a1a22"], "Coréen": ["#c43c5a", "#22305a"], "Grec": ["#3a7ac4", "#16304d"], "Turc": ["#c43c3c", "#4d1414"],
    "Libanais": ["#4a9a5a", "#7a1a1a"], "Africain": ["#c48a2a", "#3a5a1a"], "Allemand": ["#5a5a5a", "#7a1a10"] };
  const photo = (r, big) => r && r.image ? api.base + "/api/image/" + encodeURIComponent(r.id) + (big ? "?s=l" : "") : null;
  function fallback(r) {
    const c = PALETTE[r.cuisine] || ["#4a4f58", "#1e2127"];
    return h("span", { class: "cover fb", style: { backgroundImage: "radial-gradient(120% 90% at 20% 10%," + c[0] + "," + c[1] + ")" } }, svg(r.theme === "Sucré" ? ICON.cake : ICON.pot));
  }
  function cover(r, eager, big) {
    const url = photo(r, big);
    if (!url) return fallback(r);
    const img = h("img", { class: "cover", src: url, alt: "", loading: eager ? "eager" : "lazy", decoding: "async", fetchpriority: eager ? "high" : null,
      onload: (e) => e.target.classList.add("in"), onerror: (e) => e.target.replaceWith(fallback(r)) });
    if (img.complete && img.naturalWidth) img.classList.add("in");
    return img;
  }
  const stopsLabel = (r) => r.stops === 0 ? T("Tout seul") : r.stops === 1 ? T("1 arrêt") : T("{0} arrêts", r.stops);

  // ------------------------------------------------------------------ API
  const api = {
    base: "",
    token: store.get("token"),
    async call(method, path, body) {
      const headers = { "Accept": "application/json" };
      if (method !== "GET") headers["Content-Type"] = "application/json";   // le robot refuse les POST non JSON (anti-CSRF)
      if (api.token) headers["Authorization"] = "Bearer " + api.token;
      let res;
      try { res = await fetch(api.base + path, { method, headers, body: body ? JSON.stringify(body) : undefined, cache: "no-store" }); }
      catch (e) { const err = new Error(T("Robot injoignable : vérifie que tu es sur le Wi-Fi de la maison.")); err.offline = true; throw err; }
      let data = null;
      try { data = await res.json(); } catch (_) {}
      if (res.status === 401) { api.token = null; store.set("token", null); const err = new Error((data && data.error) || T("Appairage nécessaire")); err.auth = true; throw err; }
      if (!res.ok) { const err = new Error((data && data.error) || T("Erreur {0}", res.status)); err.status = res.status; err.data = data; throw err; }
      return data;
    },
    get: (p) => api.call("GET", p),
    post: (p, b) => api.call("POST", p, b || {}),
  };

  // erreurs JavaScript de ce téléphone : notées dans le journal du robot pour retrouver un bug après coup
  let reported = 0;
  function reportError(msg, where) {
    if (!api.token || reported >= 10) return;
    reported++;
    api.post("/api/logs", { level: "E", msg: String(msg || "erreur inconnue").slice(0, 400), where: (where || "") + " · page " + location.hash }).catch(() => {});
  }
  window.addEventListener("error", (e) => reportError(e.message, (e.filename || "").split("/").pop() + ":" + e.lineno));
  window.addEventListener("unhandledrejection", (e) => { const r = e.reason || {}; if (!r.offline && !r.auth) reportError(r.message || r, "promesse"); });

  // ------------------------------------------------------------------ état
  const S = {
    info: null,
    recipes: [],           // résumés
    full: {},              // fiches complètes par id
    robot: null,           // dernier /api/state
    online: true,
    nav: { theme: null, cuisine: null, plat: null, filters: [], q: "", sort: "best" },
    limit: 24,
    rtab: "ing",
    checked: {},
    picks: null,
    newSeen: new Map(),    // nouveautés Lidl : id → date de première vue sur le robot (/api/news)
    newsMax: 12,
    all: [],
    diet: (() => { try { return JSON.parse(store.get("diet") || "[]"); } catch (_) { return []; } })(),
    exclude: (() => { try { return JSON.parse(store.get("exclude") || "[]"); } catch (_) { return []; } })(),
    lastPhase: null,
  };

  // Filtres : dans un même groupe, « ou » (poulet OU bœuf) ; entre groupes, « et » (poulet ET 30 min) ;
  // les groupes « un seul » (temps, calories) se remplacent au lieu de s'additionner.
  const FGROUPS = { origine: { label: "Origine", mode: "or" }, temps: { label: "Temps", mode: "one" }, robot: { label: "Le robot", mode: "and" },
    viande: { label: "Ingrédient principal", mode: "or" }, kcal: { label: "Calories par portion", mode: "one" }, saison: { label: "Saison", mode: "and" }, listes: { label: "Mes listes", mode: "or" } };
  const FILTERS = [
    { id: "o-mc", group: "origine", label: "Monsieur Cuisine (d'origine)", short: "Monsieur Cuisine", test: (r) => r.origin === "mc" },
    { id: "o-bae", group: "origine", label: "Sélection Bae", test: (r) => r.origin === "bae" },
    { id: "o-moi", group: "origine", label: "Créées par moi", test: (r) => r.origin === "moi" },
    { id: "o-import", group: "origine", label: "Importées du web", short: "Importées", test: (r) => r.origin === "import" },
    { id: "t20", group: "temps", label: "20 min ou moins", short: "≤ 20 min", test: (r) => r.minutes > 0 && r.minutes <= 20 },
    { id: "rapide", group: "temps", label: "30 min ou moins", short: "≤ 30 min", test: (r) => r.minutes > 0 && r.minutes <= 30 },
    { id: "t45", group: "temps", label: "45 min ou moins", short: "≤ 45 min", test: (r) => r.minutes > 0 && r.minutes <= 45 },
    { id: "t60", group: "temps", label: "1 h ou moins", short: "≤ 1 h", test: (r) => r.minutes > 0 && r.minutes <= 60 },
    { id: "auto", group: "robot", label: "Le robot fait presque tout (2 arrêts max)", short: "Autonome", test: (r) => r.stops <= 2 },
    { id: "facile", group: "robot", label: "Facile", test: (r) => r.difficulty <= 1 },
    { id: "poulet", group: "viande", label: "Poulet", test: (r) => /poulet|volaille|dinde/.test(r.kw) },
    { id: "boeuf", group: "viande", label: "Bœuf", test: (r) => /boeuf|veau/.test(r.kw) },
    { id: "porc", group: "viande", label: "Porc", test: (r) => /porc|lardon|jambon/.test(r.kw) },
    { id: "agneau", group: "viande", label: "Agneau", test: (r) => /agneau|mouton/.test(r.kw) },
    { id: "poisson", group: "viande", label: "Poisson et fruits de mer", short: "Poisson", test: (r) => /saumon|poisson|cabillaud|thon|crevette|colin|moule|calamar/.test(r.kw) },
    { id: "sansviande", group: "viande", label: "Sans viande ni poisson", short: "Sans viande", test: (r) => Courses.dietOK(r, ["vege"]) },
    { id: "tresleger", group: "kcal", label: "350 kcal max", short: "≤ 350 kcal", test: (r) => Courses.kcalOf(r) > 0 && Courses.kcalOf(r) <= 350 },
    { id: "leger", group: "kcal", label: "500 kcal max", short: "≤ 500 kcal", test: (r) => Courses.kcalOf(r) > 0 && Courses.kcalOf(r) <= 500 },
    { id: "k700", group: "kcal", label: "700 kcal max", short: "≤ 700 kcal", test: (r) => Courses.kcalOf(r) > 0 && Courses.kcalOf(r) <= 700 },
    { id: "saison", group: "saison", label: "De saison (fruits et légumes du mois)", short: "De saison", test: (r) => Courses.seasonOf(r).ok },
    { id: "fav", group: "listes", label: "Favoris", test: (r) => r.favorite },
    { id: "note", group: "listes", label: "Notées 4 étoiles et plus", short: "4 étoiles et +", test: (r) => (S.notes[r.id] || {}).rating >= 4 },
    { id: "deja", group: "listes", label: "Déjà faites", test: (r) => ((S.notes[r.id] || {}).made || []).length > 0 },
    { id: "jamais", group: "listes", label: "Jamais faites", test: (r) => !((S.notes[r.id] || {}).made || []).length },
    { id: "batch", group: "listes", label: "Batch cooking", test: (r) => r.tagsN.includes("batch cooking") },
    { id: "nouveau", group: "listes", label: "Nouveautés Lidl (30 derniers jours)", short: "Nouveautés", test: (r) => S.newSeen.has(r.id) },
  ];
  const FBYID = new Map(FILTERS.map((f) => [f.id, f]));
  // un filtre gardé d'une ancienne version (régime, « Mes recettes »…) est simplement oublié
  const cleanFilters = (ids) => (ids || []).filter((id) => FBYID.has(id));
  function passFilters(r, ids) {
    const by = {};
    for (const id of ids) { const f = FBYID.get(id); if (f) (by[f.group] = by[f.group] || []).push(f); }
    return Object.entries(by).every(([g, fs]) => FGROUPS[g].mode === "and" ? fs.every((f) => f.test(r)) : fs.some((f) => f.test(r)));
  }
  const SORTS = { best: "Pertinence", fast: "Les plus rapides", auto: "Les plus autonomes", az: "De A à Z" };

  function setRecipes(list) {
    // le robot n'envoie plus « keywords » (doublon des ingrédients) : recalculé ici
    for (const r of list) { if (r.keywords == null) r.keywords = (r.ing || []).join(" "); r._ingTxt = (r.ing || []).join(" "); }
    S.all = list.map((r) => Object.assign(r, {
      tN: norm(r.title), kw: norm((r.keywords || "") + " " + (r._ingTxt || "") + " " + r.title + " " + r.cuisine), tagsN: (r.tags || []).map(norm),
      ingN: " " + norm((r.keywords || "") + " " + (r._ingTxt || "") + " " + r.title) + " ",
      // d'où vient la recette : Monsieur Cuisine (Lidl, d'origine), sélection Bae, créée par moi, importée du web
      origin: /^web-/.test(r.id) ? "mc" : /^(perso|monde)-/.test(r.id) ? "bae" : (r.tags || []).some((t) => norm(t) === "importee") ? "import" : "moi",
    }));
    S.byId = new Map(S.all.map((r) => [r.id, r]));
    applyDiet();
  }
  // régime choisi (sans porc, halal…) : les recettes qui ne conviennent pas disparaissent de partout
  // aliments que je ne mange pas / allergies : une recette qui en contient (dans ses ingrédients ou son titre) disparaît
  const EXPAND = { "fruits de mer": ["crevette", "moule", "calamar", "homard", "crabe", "langoustine", "saint jacques", "poulpe", "seiche", "palourde", "huitre", "encornet"],
    "champignon": ["champignon", "cepe", "girolle", "morille", "shiitake", "pleurote", "trompette"], "piment": ["piment", "harissa", "cayenne", "jalapeno", "sriracha", "chili"],
    "poisson": ["poisson", "saumon", "thon", "cabillaud", "colin", "sardine", "maquereau", "truite", "merlu", "lieu noir", "dorade", "anchois"],
    "fromage": ["fromage", "parmesan", "gruyere", "emmental", "comte", "mozzarella", "feta", "chevre", "ricotta", "mascarpone", "cheddar", "camembert", "roquefort", "reblochon"],
    "noix": ["noix", "noisette", "amande", "pistache", "cajou", "pecan", "macadamia"], "alcool": ["vin", "biere", "rhum", "cognac", "calvados", "porto", "kirsch", "liqueur", "whisky", "vodka", "champagne", "cidre"] };
  const exRe = (w) => { const k = norm(w).trim(); if (!k) return null;
    const words = (EXPAND[k] || EXPAND[k.replace(/s$/, "")] || [k]).map((x) => x.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replace(/s$/, "") + "(s|x)?");
    return new RegExp("[^a-z](" + words.join("|") + ")[^a-z]"); };
  const okFor = (r) => !!r && Courses.dietOK(r, S.diet) && !(S.exRes || []).some((re) => re.test(r.ingN || ""));
  function applyDiet() {
    S.exRes = (S.exclude || []).map(exRe).filter(Boolean);
    // mode enfant : recettes faciles, sans piment ni alcool
    const kid = S.settings && S.settings.kid;
    S.recipes = (S.all || []).filter((r) => okFor(r) && (!kid || (r.difficulty <= 1 && !/piment|harissa|\bvin\b|rhum|alcool|cayenne/.test(r.kw))));
    S.picks = null;
  }
  // la liste est gardée sur le téléphone : l'appli s'affiche tout de suite, puis se met à jour en arrière-plan
  function cachedRecipes() { try { const c = JSON.parse(store.get("recipes") || "null"); if (c && c.list) { setRecipes(c.list); return true; } } catch (_) {} return false; }
  async function loadRecipes() {
    const data = await api.get("/api/recipes");
    const list = data.recipes || [];
    setRecipes(list.map((r) => Object.assign({}, r)));
    try { store.set("recipes", JSON.stringify({ list })); } catch (_) {}
    await loadNews();
  }
  // nouveautés Lidl (date de première vue sur le robot) : sans profil côté robot, filtrées ici par le régime (S.recipes)
  async function loadNews() {
    try { const d = await api.get("/api/news"); S.newSeen = new Map((d.news || []).map((x) => [x.id, x.seen])); S.newsMax = d.max || 12; S.picks = null; }
    catch (_) { /* robot plus ancien ou hors ligne : pas de nouveautés */ }
  }
  // fiche complète chargée dès que le doigt touche la carte (avant même qu'il se lève)
  const pending = {};
  function prefetch(id) {
    if (S.full[id]) return Promise.resolve(S.full[id]);
    if (pending[id]) return pending[id];
    return (pending[id] = api.get("/api/recipes/" + encodeURIComponent(id)).then((r) => (S.full[id] = r)).catch(() => null).finally(() => delete pending[id]));
  }

  // recherche tolérante aux fautes : un mot absent est comparé aux mots du titre (« passuj » trouve « pasulj »)
  function wordMatch(r, w) {
    if (r.kw.includes(w)) return true;
    if (w.length < 4) return false;
    const max = w.length >= 6 ? 2 : 1;
    r.tW = r.tW || r.tN.split(/[^a-z0-9]+/).filter((x) => x.length > 2);
    return r.tW.some((t) => Guide.lev(w, t, max) <= max);
  }
  function filtered(nav, pool) {
    const words = norm(nav.q).split(/[,;]+|\s+et\s+|\s+/).map((w) => w.trim()).filter((w) => w.length > 1);
    const ids = cleanFilters(nav.filters);
    return (pool || S.recipes).filter((r) =>
      (!nav.theme || r.theme === nav.theme) && (!nav.cuisine || r.cuisine === nav.cuisine) && (!nav.plat || r.plat === nav.plat) &&
      passFilters(r, ids) && words.every((w) => wordMatch(r, w)));
  }
  function sorted(list, how) {
    const az = (a, b) => a.title.localeCompare(b.title, LOC());
    if (how === "fast") return list.sort((a, b) => (a.minutes || 999) - (b.minutes || 999) || az(a, b));
    if (how === "auto") return list.sort((a, b) => a.stops - b.stops || (a.minutes || 999) - (b.minutes || 999));
    if (how === "az") return list.sort(az);
    // pertinence : favoris, avec photo, de saison, autonome, pas trop long ; à égalité, un mélange qui change chaque jour
    const day = new Date().toDateString();
    const jitter = (r) => { let x = 0; for (const c of r.id + day) x = (x * 31 + c.charCodeAt(0)) >>> 0; return (x % 1000) / 1000; };
    // ce qu'on cherche le plus souvent passe devant (plats, soupes, desserts) ; confitures, sauces, boissons, bases derrière
    const kind = (r) => /^(Plats|Soupes)/.test(r.plat || "") ? 2.5 : /Entrées|Desserts|Gâteaux|Tartes|Accompagnements/.test(r.plat || "") ? 1.5
      : /Confitures|Sauces|bases|Boissons|Confiseries|Bébé|Condiments|Épices|Pâtes à tartiner/i.test(r.plat || "") || /confiture|gelee|sirop|liqueur|chutney|sel aromatise|sucre (aromatise|glace|vanille)/.test(r.tN || "") ? -3 : 0;
    const score = (r) => kind(r) + (r.favorite ? 6 : 0) + (r.image ? 3 : 0) + (Courses.seasonOf(r).ok ? 2 : 0) + (r.stops <= 2 ? 1.5 : 0) + (r.minutes > 0 && r.minutes <= 45 ? 1 : 0) + jitter(r) * 2;
    const sc = new Map(list.map((r) => [r, score(r)]));
    return list.sort((a, b) => sc.get(b) - sc.get(a) || az(a, b));
  }
  function countBy(list, key) {
    const m = new Map();
    for (const r of list) if (r[key]) m.set(r[key], (m.get(r[key]) || 0) + 1);
    return [...m.entries()].sort((a, b) => (a[0] === "Autres") - (b[0] === "Autres") || b[1] - a[1]);
  }

  // sélections du jour (stables pendant la journée)
  function seeded(list, n, salt) {
    const a = list.slice(); const d = new Date();
    let s = (d.getFullYear() * 372 + d.getMonth() * 31 + d.getDate()) * 7919 + (salt || 0);
    for (let i = a.length - 1; i > 0; i--) { s = (s * 1103515245 + 12345) % 2147483648; const j = s % (i + 1); [a[i], a[j]] = [a[j], a[i]]; }
    return a.slice(0, n);
  }
  // un vrai repas : pas une technique (« Émincer des oignons »), une boisson, un condiment ou une base
  const meal = (r) => r.minutes >= 10 && !/^(émincer|hacher|râper|mixer|cuire|préparer|faire|sel|sucre|beurre|bouillon|fond|pâte|sauce|vinaigrette|mayonnaise|pesto)\b|\b(eau|jus|boisson|smoothie|infusion|thé|sirop|épices|condiment)\b/i.test(r.title);
  function picks() {
    if (S.picks) return S.picks;
    const nice = S.recipes.filter((r) => r.image);
    S.picks = {
      hero: seeded(nice.filter((r) => r.theme === "Salé" && r.plat === "Plats" && r.stops <= 3 && meal(r) && r.minutes <= 90), 1, 1)[0] || nice[0],
      // un vrai repas : pas une technique (« Émincer des oignons »), pas une boisson
      tonight: seeded(nice.filter((r) => r.minutes >= 10 && r.minutes <= 30 && r.theme === "Salé" && r.plat === "Plats" && r.stops <= 3 && meal(r)), 10, 2),
      alone: seeded(nice.filter((r) => r.stops <= 1), 10, 3),
      sweet: seeded(nice.filter((r) => r.theme === "Sucré" && r.stops <= 3), 10, 4),
      world: seeded(S.recipes.filter((r) => r.cuisine && r.cuisine !== "Français" && r.theme === "Salé"), 10, 5),
      salty: seeded(nice.filter((r) => r.theme === "Salé" && r.plat === "Plats"), 1, 6)[0],
      news: S.newSeen.size ? S.recipes.filter((r) => S.newSeen.has(r.id)).sort((a, b) => S.newSeen.get(b.id) - S.newSeen.get(a.id) || (a.id < b.id ? -1 : 1)).slice(0, S.newsMax) : [],
      sugar: seeded(nice.filter((r) => r.theme === "Sucré" && /gateau|tarte|fondant|chocolat/.test(r.tN)), 1, 7)[0],
    };
    return S.picks;
  }
  const goRecipes = (patch) => { S.nav = Object.assign({ theme: null, cuisine: null, plat: null, filters: [], q: "", sort: "best" }, patch); S.limit = 24; location.hash = "#recettes"; };
  const openRecipe = (id) => { S.rtab = "ing"; prefetch(id); location.hash = "#recette/" + encodeURIComponent(id); };

  // ------------------------------------------------------------------ son et alertes
  let audio = null;
  document.addEventListener("pointerdown", () => {
    if (!audio) { try { audio = new (window.AudioContext || window.webkitAudioContext)(); } catch (_) {} }
    if (audio && audio.state === "suspended") audio.resume();
  }, { passive: true });
  function beep(times) {
    if (navigator.vibrate) navigator.vibrate(times === 1 ? 200 : [250, 120, 250, 120, 250]);
    if (!audio) return;
    const t0 = audio.currentTime;
    for (let i = 0; i < (times || 3); i++) {
      const o = audio.createOscillator(), g = audio.createGain();
      o.frequency.value = 880; o.type = "sine";
      g.gain.setValueAtTime(0.0001, t0 + i * 0.32); g.gain.exponentialRampToValueAtTime(0.4, t0 + i * 0.32 + 0.02);
      g.gain.exponentialRampToValueAtTime(0.0001, t0 + i * 0.32 + 0.22);
      o.connect(g).connect(audio.destination); o.start(t0 + i * 0.32); o.stop(t0 + i * 0.32 + 0.25);
    }
  }

  // ------------------------------------------------------------------ fenêtres (courtes : appairage, lancer, arrêter…)
  // Aucun geste à faire : on ferme avec un bouton ou en touchant le fond. Le défilement se fait sur la fenêtre entière
  // (fiable sur iPhone). Tout ce qui est long (mode manuel, filtres) est une page normale, pas une fenêtre.
  let sheetBack = null;   // élément qui avait le focus avant la fenêtre (rendu à la fermeture)
  // drapeau discret de l'accueil : un appui propose français ou anglais (les autres langues restent dans Réglages)
  const FLAGS = {
    fr: '<svg viewBox="0 0 30 20" aria-hidden="true"><rect width="10" height="20" fill="#0055A4"/><rect x="10" width="10" height="20" fill="#fff"/><rect x="20" width="10" height="20" fill="#EF4135"/></svg>',
    en: '<svg viewBox="0 0 60 30" aria-hidden="true"><clipPath id="uk"><path d="M30,15h30v15zv15h-30zh-30v-15zv-15h30z"/></clipPath><path d="M0,0v30h60v-30z" fill="#012169"/><path d="M0,0 60,30M60,0 0,30" stroke="#fff" stroke-width="6"/><path d="M0,0 60,30M60,0 0,30" clip-path="url(#uk)" stroke="#C8102E" stroke-width="4"/><path d="M30,0v30M0,15h60" stroke="#fff" stroke-width="10"/><path d="M30,0v30M0,15h60" stroke="#C8102E" stroke-width="6"/></svg>',
  };
  function flag(code) { const s = h("span", { class: "flag" }); s.innerHTML = FLAGS[code] || FLAGS.fr; return s; }
  function curUiLang() { const l = window.I18n ? window.I18n.lang() : "fr"; return l === "en" ? "en" : "fr"; }
  function langBtn() {
    return h("button", { class: "icon-btn lang-btn", "aria-label": T("Langue · Language · Sprache"), title: T("Langue · Language · Sprache"), onclick: () => openSheet(
      h("div", { class: "grab" }),
      h("h2", null, "Langue · Language"),
      h("div", { class: "lang-pick" }, [["fr", "Français"], ["en", "English"]].map(([code, lbl]) =>
        h("button", { class: "lang-opt", "aria-pressed": String(curUiLang() === code), onclick: () => { if (window.I18n) window.I18n.setLang(code); closeSheet(); render(); } }, flag(code), h("span", null, lbl)))),
    ) }, flag(curUiLang()));
  }

  function openSheet(...content) {
    if (sheet.hidden) sheetBack = document.activeElement;
    sheet.innerHTML = "";
    const panel = h("div", { class: "panel", role: "dialog", "aria-modal": "true", tabindex: "-1" }, ...content);
    const t = panel.querySelector("h1,h2,h3"); if (t) { t.id = "sheet-t"; panel.setAttribute("aria-labelledby", "sheet-t"); }
    sheet.append(panel); sheet.hidden = false; sheet.scrollTop = 0; document.body.classList.add("locked");
    const f = panel.querySelector("input:not([type=checkbox])"); setTimeout(() => (f || panel).focus(), 60);
  }
  function closeSheet() { sheet.hidden = true; sheet.innerHTML = ""; document.body.classList.remove("locked"); if (sheetBack && sheetBack.isConnected) sheetBack.focus(); sheetBack = null;
    // pendant une feuille, l'écran de cuisson n'est pas redessiné : on rattrape l'étape à la fermeture
    if (route().name === "cuisson" && S.robot && cookKey() !== S.cookKey) { S.cookKey = cookKey(); render(); } }
  sheet.addEventListener("click", (e) => { if (e.target === sheet) closeSheet(); });
  document.addEventListener("keydown", (e) => { if (e.key === "Escape" && !sheet.hidden) closeSheet(); });

  function pairSheet(then) {
    const inputs = [0, 1, 2, 3, 4, 5].map((i) => h("input", { inputmode: "numeric", maxlength: "1", "aria-label": T("Chiffre {0}", i + 1), autocomplete: "one-time-code", id: "pair-" + i }));
    const err = h("p", { class: "err", role: "alert", hidden: true });
    async function submit() {
      const code = inputs.map((x) => x.value).join("");
      if (code.length < 6) return;
      try {
        const r = await api.post("/api/pair", { code, device: navigator.userAgent.slice(0, 80) });
        api.token = r.token; store.set("token", r.token); closeSheet(); toast(T("Téléphone appairé")); if (then) then();
        // les réglages réservés aux téléphones appairés (canal ntfy) arrivent maintenant
        loadShared().then(() => { if (route().name === "reglages" && sheet.hidden) render(); });
      } catch (e) { err.textContent = e.message; err.hidden = false; inputs.forEach((x) => (x.value = "")); inputs[0].focus(); }
    }
    inputs.forEach((inp, i) => {
      inp.addEventListener("input", () => { inp.value = inp.value.replace(/\D/g, "").slice(-1); if (inp.value && inputs[i + 1]) inputs[i + 1].focus(); submit(); });
      inp.addEventListener("keydown", (e) => { if (e.key === "Backspace" && !inp.value && inputs[i - 1]) inputs[i - 1].focus(); });
    });
    openSheet(
      h("h2", null, T("Appairer ce téléphone")),
      h("p", { class: "muted" }, T("Sur le robot : Réglages › Appli téléphone › « Appairer un téléphone ». Tape ici le code à 6 chiffres qui s'affiche. Une seule fois par téléphone.")),
      h("div", { class: "code" }, inputs), err,
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler")));
  }

  // ------------------------------------------------------------------ éléments mis à jour en direct
  function robotChip() {
    const st = S.robot, run = st && st.run;
    let cls = "", label = T("Hors ligne");
    if (S.online && st) {
      if (run && ["add", "hand", "countdown", "done", "paused"].includes(run.phase)) { cls = "alert"; label = run.phase === "done" ? T("C'est prêt") : run.phase === "paused" ? T("En pause") : run.phase === "countdown" ? T("Reprise…") : T("À toi"); }
      else if (run) { cls = "busy"; label = clock(run.remainingMs); }
      else if (st.machine.ready) { cls = "ready"; label = T("Prêt"); }
      else label = T("Pas prêt");
    }
    return h("button", { class: "robot-chip " + cls, "data-live": "chip", "aria-label": T("État du robot : {0}", label), onclick: () => (location.hash = "#cuisson") }, h("i"), h("span", { class: "num" }, label));
  }

  function statusCard() {
    const st = S.robot, run = st && st.run;
    if (!S.online || !st) return h("div", { class: "status-card off", "data-live": "status" }, h("span", { class: "dot" }), h("div", { class: "txt" }, h("b", null, T("Robot injoignable")), h("span", null, T("Le téléphone doit être sur le Wi-Fi de la maison."))));
    if (!run) return h("div", { class: "status-card idle", "data-live": "status" }, h("span", { class: "dot" + (st.machine.ready ? " ok" : "") }),
      h("div", { class: "txt" }, h("b", null, st.machine.ready ? T("Robot prêt") : T("Robot pas prêt")), h("span", null, st.machine.ready ? T("Choisis une recette, il s'occupe du reste.") : (st.machine.message || ""))));
    const alert = ["add", "hand", "countdown", "done", "paused"].includes(run.phase);
    const p = run.stepMs ? Math.round(100 * (1 - run.remainingMs / run.stepMs)) : 0;
    const line = run.phase === "add" || run.phase === "hand" ? T("À toi : {0}", run.text) : run.phase === "done" ? T("C'est prêt") :
      run.phase === "countdown" ? T("Reprise dans {0} s", run.countdown) : run.phase === "paused" ? T("En pause") : T("Étape {0}/{1} · reste {2}", run.step + 1, run.steps, clock(run.remainingMs));
    return h("a", { class: "status-card " + (alert ? "alert" : "busy"), href: "#cuisson", "data-live": "status" }, h("div", { class: "ring", style: { "--p": p } }),
      h("div", { class: "txt" }, h("b", null, run.title), h("span", null, line)), h("span", { class: "go" }, svg(ICON.arrow)));
  }

  function refreshLive() {
    // remplacé seulement si le contenu change : pas d'animation relancée, pas de clignotement
    document.querySelectorAll("[data-live]").forEach((el) => { const n = el.dataset.live === "chip" ? robotChip() : statusCard(); if (n.outerHTML !== el.outerHTML) el.replaceWith(n); });
  }

  // ------------------------------------------------------------------ cartes
  function recipeCard(r) {
    return h("button", { class: "card", onpointerdown: () => prefetch(r.id), onclick: () => openRecipe(r.id) },
      h("span", { class: "ph" }, cover(r),
        h("span", { class: "pill" + (r.stops <= 2 ? " good" : ""), "aria-hidden": "true" }, svg(ICON.auto), stopsLabel(r)),
        r.favorite ? h("span", { class: "fav-dot" }, svg(ICON.heartFull)) : null),
      h("span", { class: "ct" }, h("b", null, r.title),
        h("span", { class: "meta" }, [r.minutes ? minutes(r.minutes) : null, TL(r.cuisine)].filter(Boolean).join(" · ")),
        h("span", { class: "sr-only" }, ", " + stopsLabel(r))));
  }
  function shelf(title, list, more) {
    if (!list || !list.length) return null;
    return h("section", { class: "shelf" },
      h("div", { class: "section-h" }, h("h2", null, title), more ? h("button", { class: "link", onclick: more }, T("Tout voir")) : null),
      h("div", { class: "grid" }, list.slice(0, 4).map(recipeCard)));
  }
  function cuisineTile(name, count, list, on, onclick) {
    const rep = name ? list.find((r) => r.cuisine === name && r.image) : null;
    return h("button", { class: "cuis" + (on ? " on" : ""), "aria-pressed": String(!!on), onclick },
      h("span", { class: "ph" }, name ? (rep ? cover(rep) : fallback({ cuisine: name })) : h("span", { class: "cover fb all" }, svg(ICON.globe))),
      h("b", null, name ? TL(name) : T("Toutes")), h("span", { class: "n num" }, count));
  }

  // ------------------------------------------------------------------ ACCUEIL
  // bannière de soutien, tout en haut de l'accueil : une bande fine et sobre (pas de mendicité, pas d'animation) ;
  // la croix la masque 30 jours sur ce téléphone
  function donBanner() {
    if (Number(store.get("donHide") || 0) > Date.now()) return null;
    const box = h("div", { class: "don-banner", role: "note" },
      h("span", { class: "dn-tx" }, h("b", null, T("Sans pub, fait maison.")), " ",
        h("a", { href: DON, target: "_blank", rel: "noopener" }, T("Soutenir le projet"), h("span", { class: "dn-arrow", "aria-hidden": "true" }, " →"))),
      h("button", { class: "dn-x", "aria-label": T("Masquer pendant 30 jours"), onclick: () => { store.set("donHide", String(Date.now() + 30 * 86400000)); box.remove(); } }, svg(ICON.x)));
    return box;
  }
  // Accueil épuré : une seule chose par rangée — l'envie, l'idée du jour, 4 accès, une sélection.
  // (Salé/Sucré, Profil, Autonome, De saison : à un appui dans Recettes, ses filtres et les Réglages.)
  function pageHome() {
    const hour = new Date().getHours();
    const JOURS = ["Dimanche", "Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi"];
    const hello = T(hour < 5 || hour >= 18 ? "{0} soir" : hour < 12 ? "{0} matin" : hour < 14 ? "{0} midi" : "{0} après-midi", T(JOURS[new Date().getDay()]));
    const P = picks();
    const search = h("input", { type: "search", enterkeyhint: "search", placeholder: T("J'ai envie de… poulet, léger"), id: "home-q", "aria-label": T("De quoi as-tu envie ?") });
    search.addEventListener("keydown", (e) => { if (e.key === "Enter" && search.value.trim()) { S.wish = search.value; location.hash = "#envie"; } });
    const favs = S.recipes.filter((r) => r.favorite);
    const surprise = () => { const pool = S.recipes.filter((r) => r.image && r.stops <= 2); if (pool.length) openRecipe(pool[Math.floor(Math.random() * pool.length)].id); };
    const hero = P.hero;
    return [
      donBanner(),
      S.settings.kid ? kidBadges() : null,
      h("header", { class: "top home-top" },
        h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Bae · {0}", new Date().toLocaleDateString(LOC(), { weekday: "long", day: "numeric", month: "long" }))), h("h1", null, hello)),
        h("div", { class: "home-actions" }, langBtn(), robotChip(), h("a", { class: "icon-btn gear", href: "#reglages", "aria-label": T("Réglages") }, svg(ICON.gear)))),
      // la carte d'état n'apparaît que pendant une cuisson (au repos, la pastille « Prêt » suffit)
      S.robot && S.robot.run ? statusCard() : null,
      h("div", { class: "wishbox one" }, h("label", { class: "search" }, svg(ICON.spark), search),
        h("button", { class: "icon-btn dice", onclick: surprise, "aria-label": T("Surprise : une recette au hasard"), title: T("Surprise") }, svg(ICON.dice))),
      hero ? h("button", { class: "hero-card", onclick: () => openRecipe(hero.id) }, cover(hero, true),
        h("span", { class: "shade" }),
        h("span", { class: "hc-txt" }, h("span", { class: "eyebrow light" }, T("Idée du jour")), h("b", null, hero.title),
          h("span", { class: "meta" }, [minutes(hero.minutes), TL(hero.cuisine), stopsLabel(hero)].filter(Boolean).join(" · "))),
        h("span", { class: "hc-go" }, svg(ICON.play))) : null,
      // 4 accès rapides, sur une rangée (2 × 2 sur téléphone)
      h("div", { class: "quick four" },
        h("a", { class: "qt", href: "#frigo" }, svg(ICON.fridge), h("b", null, T("Mon frigo")), h("span", null, T("avec ce que j'ai"))),
        h("a", { class: "qt", href: "#semaine" }, svg(ICON.cart), h("b", null, T("Ma semaine")), h("span", null, T("repas et courses"))),
        h("button", { class: "qt", onclick: () => goRecipes({ filters: ["rapide"] }) }, svg(ICON.clock), h("b", null, T("Rapide")), h("span", null, T("30 min max"))),
        h("button", { class: "qt", onclick: () => goRecipes({ filters: ["fav"] }) }, svg(ICON.heart), h("b", null, T("Favoris")), h("span", null, favs.length ? T(favs.length > 1 ? "{0} recettes" : "{0} recette", favs.length) : T("à remplir")))),
      shelf(T("Nouveautés"), P.news, () => goRecipes({ filters: ["nouveau"] })),
      shelf(T("Ce soir, vite fait"), P.tonight, () => goRecipes({ theme: "Salé", filters: ["rapide"], sort: "fast" })),
      devBox(),
    ];
  }

  // ------------------------------------------------------------------ RECETTES : thème › cuisine › plat › filtres
  function pageRecipes() {
    const nav = S.nav;
    const set = (patch) => { Object.assign(S.nav, patch); S.limit = 24; render(); };

    const q = h("input", { type: "search", enterkeyhint: "search", placeholder: T("Un plat, des ingrédients…"), value: nav.q, id: "rec-q", "aria-label": T("Rechercher") });
    // résultats tout de suite ; compteurs (cuisines, types) recalculés dès qu'on arrête de taper
    q.addEventListener("input", () => { S.nav.q = q.value; S.limit = 24; clearTimeout(pageRecipes.u); pageRecipes.u = setTimeout(updateResults, 120); clearTimeout(pageRecipes.t); pageRecipes.t = setTimeout(refreshFacets, 250); });   // une grille par rafale de frappe
    q.addEventListener("keydown", (e) => { if (e.key === "Enter") q.blur(); });
    const filterBtn = h("button", { class: "filter-btn" + (nav.filters.length ? " on" : ""), onclick: filterSheet, "aria-label": T("Filtres") }, svg(ICON.sliders),
      nav.filters.length ? h("span", { class: "count num" }, nav.filters.length) : null);

    const themed = S.recipes.filter((r) => !nav.theme || r.theme === nav.theme);
    const seg = h("div", { class: "seg", role: "tablist" }, [[null, T("Tout")], ["Salé", TL("Salé")], ["Sucré", TL("Sucré")]].map(([t, l]) =>
      h("button", { role: "tab", "aria-selected": String(nav.theme === t), onclick: () => set({ theme: t, cuisine: null, plat: null }) }, l)));
    // compteurs = exactement ce qu'on obtiendra en touchant : recherche et filtres compris.
    // Recalculés en place pendant la frappe (sans reconstruire la page : le clavier de l'iPhone reste ouvert).
    function facets() {
    // cuisine et type de plat : deux listes déroulantes côte à côte (un appui, rien à faire glisser) ;
    // les nombres = exactement ce qu'on obtiendra (recherche et filtres compris)
    const scope = filtered(Object.assign({}, nav, { cuisine: null, plat: null }));
    const cuisineCounts = countBy(scope, "cuisine");
    if (nav.cuisine && !cuisineCounts.some(([c]) => c === nav.cuisine)) cuisineCounts.push([nav.cuisine, 0]);
    const cuisines = h("label", { class: "pick" }, h("span", { class: "sr-only" }, T("Cuisine")),
      h("select", { id: "f-cuisine", onchange: (e) => set({ cuisine: e.target.value || null, plat: null }) },
        h("option", { value: "" }, T("Toutes cuisines")),
        cuisineCounts.map(([c, n]) => h("option", { value: c, selected: nav.cuisine === c }, TL(c) + " (" + n + ")"))));
    const plats = countBy(filtered(Object.assign({}, nav, { plat: null })), "plat");
    if (nav.plat && !plats.some(([p]) => p === nav.plat)) plats.push([nav.plat, 0]);
    const platRow = h("label", { class: "pick" }, h("span", { class: "sr-only" }, T("Type de plat")),
      h("select", { id: "f-plat", onchange: (e) => set({ plat: e.target.value || null }) },
        h("option", { value: "" }, T("Tous les plats")),
        plats.map(([p, n]) => h("option", { value: p, selected: nav.plat === p }, TL(p) + " (" + n + ")"))));
    return [cuisines, platRow];
    }
    let [cuisines, platRow] = facets();
    function refreshFacets() {
      const [c, p] = facets();
      cuisines.replaceWith(c); platRow.replaceWith(p); cuisines = c; platRow = p;
    }
    nav.filters = cleanFilters(nav.filters);
    const active = nav.filters.length ? h("div", { class: "chips" }, nav.filters.map((id) => {
      const f = FBYID.get(id);
      return f ? h("button", { class: "chip active", onclick: () => { nav.filters = nav.filters.filter((x) => x !== id); S.limit = 24; render(); } }, T(f.short || f.label), svg(ICON.x)) : null;
    })) : null;

    // tri : bouton-icône à côté des filtres (le vrai <select> natif, invisible, est posé dessus : un appui ouvre la liste)
    const sortSel = h("select", { "aria-label": T("Trier"), onchange: (e) => { S.nav.sort = e.target.value; S.limit = 24; sortBtn.classList.toggle("on", e.target.value !== "best"); updateResults(); } },
      Object.entries(SORTS).map(([k, l]) => h("option", { value: k, selected: nav.sort === k }, T(l))));
    const sortBtn = h("label", { class: "filter-btn sort-btn" + (nav.sort && nav.sort !== "best" ? " on" : "") }, svg(ICON.sort), sortSel);
    const countEl = h("span", { class: "rcount num" });
    const resultsHead = h("div", { class: "result-h" });
    const grid = h("div", { class: "grid" });
    const more = h("div", { class: "more" });
    let list = [];
    function fill(from) {
      grid.append(...list.slice(from, S.limit).map(recipeCard));
      more.hidden = list.length <= S.limit;
    }
    function updateResults() {
      list = sorted(filtered(S.nav), S.nav.sort);
      // recettes qui correspondent mais sont masquées par le régime : on le dit, avec un moyen de les voir
      const hidden = S.nav.q && (S.diet || []).length ? filtered(S.nav, S.all).filter((r) => !Courses.dietOK(r, S.diet)) : [];
      const many = list.length > 1 || (list.length === 0 && window.I18n && window.I18n.lang() !== "fr");
      countEl.textContent = T(many ? "{0} recettes" : "{0} recette", list.length.toLocaleString(LOC())) + (S.nav.sort && S.nav.sort !== "best" ? " · " + T(SORTS[S.nav.sort]).toLowerCase() : "");
      fillEl(resultsHead,
        hidden.length ? h("p", { class: "note hidden-diet" }, T(hidden.length > 1 ? "{0} recettes masquées par ton régime ({1}) : " : "{0} recette masquée par ton régime ({1}) : ", hidden.length, dietLabel()),
          hidden.slice(0, 3).map((r) => h("button", { class: "link", onclick: () => openRecipe(r.id) }, r.title)), " ") : null);
      grid.replaceChildren();
      if (!list.length) grid.append(h("div", { class: "empty" }, h("b", null, T("Aucune recette")), h("span", null, T("Enlève un filtre ou change de cuisine.")),
        nav.filters.length || nav.q ? h("button", { class: "btn ghost small", onclick: () => { S.nav.filters = []; S.nav.q = ""; render(); } }, T("Tout effacer")) : null));
      fill(0);
    }
    const io = "IntersectionObserver" in window ? new IntersectionObserver((es) => {
      if (!more.isConnected) { io.disconnect(); return; }   // page quittée : l'observateur ne garde pas l'ancienne liste
      if (es.some((e) => e.isIntersecting) && list.length > S.limit) { const from = S.limit; S.limit += 24; fill(from); }
    }, { rootMargin: "600px" }) : null;
    if (io) io.observe(more); else more.append(h("button", { class: "btn ghost", onclick: () => { const from = S.limit; S.limit += 24; fill(from); } }, T("Afficher plus")));
    updateResults();

    return [
      h("header", { class: "top rtop" }, h("div", { class: "left" }, h("h1", null, nav.cuisine ? TL(nav.cuisine) : nav.theme ? TL(nav.theme) : T("Recettes")), countEl),
        h("a", { class: "icon-btn", href: "#creer", "aria-label": T("Créer une recette") }, svg(ICON.plus)), robotChip()),
      h("div", { class: "sticky" }, h("div", { class: "searchbar" }, h("label", { class: "search" }, svg(ICON.search), q), sortBtn, filterBtn), seg),
      h("div", { class: "picks" }, cuisines, platRow), active, resultsHead, grid, more,
    ];
  }

  function filterSheet() { S.fdraft = cleanFilters(S.nav.filters); location.hash = "#filtres"; }
  function pageFilters() {
    const draft = S.fdraft || (S.fdraft = cleanFilters(S.nav.filters));
    const apply = h("button", { class: "btn primary big", onclick: () => { S.nav.filters = draft.slice(); S.limit = 24; S.fdraft = null; location.hash = "#recettes"; } });
    const refresh = () => {
      const n = filtered(Object.assign({}, S.nav, { filters: draft })).length;
      const many = n > 1 || (n === 0 && window.I18n && window.I18n.lang() !== "fr");
      apply.textContent = n ? T("Voir {0}", T(many ? "{0} recettes" : "{0} recette", n.toLocaleString(LOC()))) : T("Aucune recette");
      apply.disabled = !n;
      view.querySelectorAll(".chip[data-f]").forEach((c) => c.setAttribute("aria-pressed", String(draft.includes(c.dataset.f))));
    };
    const toggle = (f) => {
      const i = draft.indexOf(f.id);
      if (i >= 0) draft.splice(i, 1);
      else { if (FGROUPS[f.group].mode === "one") for (let j = draft.length - 1; j >= 0; j--) if (FBYID.get(draft[j]).group === f.group) draft.splice(j, 1); draft.push(f.id); }
      refresh();
    };
    const hint = { or: T("un ou plusieurs"), one: T("un seul"), and: "" };
    setTimeout(refresh, 0);
    return [
      h("header", { class: "top sub" }, backBtn("#recettes"), h("div", { class: "left" }, h("h1", null, T("Filtres"))),
        h("button", { class: "link", onclick: () => { draft.length = 0; refresh(); } }, T("Tout effacer"))),
      h("a", { class: "link small", href: "#profil" }, T("Régime, allergies et aliments exclus : Mon profil")),
      ...Object.entries(FGROUPS).map(([g, G]) => h("div", { class: "fgroup" }, h("span", { class: "eyebrow" }, T(G.label), hint[G.mode] ? h("span", { class: "muted" }, " · " + hint[G.mode]) : null),
        h("div", { class: "chips wrap" }, FILTERS.filter((f) => f.group === g).map((f) => h("button", { class: "chip", "data-f": f.id, "aria-pressed": String(draft.includes(f.id)), onclick: () => toggle(f) }, T(f.label)))))),
      h("div", { class: "cta-bar" }, apply),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ FICHE RECETTE
  function recipeView(r0, showOrig = S.showOrig) {
    if (!showOrig || !r0 || !r0.translated) return r0;
    return Object.assign({}, r0, {
      title: r0.origTitle || r0.title,
      notes: r0.origNotes !== undefined ? r0.origNotes : r0.notes,
      ingredients: (r0.ingredients || []).map((g) => Object.assign({}, g, {
        group: g.origGroup !== undefined ? g.origGroup : g.group,
        items: (g.items || []).map((it) => Object.assign({}, it, { name: it.orig || it.name })),
      })),
      steps: (r0.steps || []).map((s) => Object.assign({}, s, {
        text: s.orig || s.text,
        weigh: s.weigh && s.weigh.orig ? Object.assign({}, s.weigh, { label: s.weigh.orig }) : s.weigh,
      })),
    });
  }

  async function pageRecipe(id) {
    let rRaw = S.full[id];
    if (!rRaw) rRaw = (await prefetch(id)) || (S.full[id] = await api.get("/api/recipes/" + encodeURIComponent(id)));
    const r = recipeView(rRaw);
    const sum = S.byId && S.byId.get(id) || {};
    const all = Object.assign({}, sum, r);
    const favBtn = h("button", { class: "round favbtn" + (sum.favorite ? " on" : ""), "aria-label": sum.favorite ? T("Retirer des favoris") : T("Ajouter aux favoris"), onclick: async () => {
      try { await api.post("/api/favorite", { id, on: !sum.favorite }); sum.favorite = !sum.favorite; S.picks = null; favBtn.classList.toggle("on", sum.favorite); favBtn.replaceChildren(svg(sum.favorite ? ICON.heartFull : ICON.heart)); toast(sum.favorite ? T("Ajoutée aux favoris") : T("Retirée des favoris")); }
      catch (e) { if (e.auth) pairSheet(); else toast(e.message); } } }, svg(sum.favorite ? ICON.heartFull : ICON.heart));
    const stops = r.stops;
    const machineSteps = r.steps.filter((s) => s.machine).length;
    const checked = S.checked[id] || (S.checked[id] = new Set());
    S.scaleBy = S.scaleBy || {};
    const f = factorOf(r), people = S.scaleBy[id] || r.servings;
    const setPeople = (n) => { if (!r.servings) return; S.scaleBy[id] = Math.max(1, Math.min(r.servings * 4, n)); render(); };
    // limite : 2,2 kg dans le bol, ou la recette d'origine si elle dépasse déjà (partie vapeur ou four)
    const load = bowlLoad(r, f), bowlMax = Math.max(2200, bowlLoad(r, 1));
    const nIng = r.ingredients.reduce((n, g) => n + g.items.length, 0);
    const tab = (k, l) => h("button", { role: "tab", "aria-selected": String(S.rtab === k), onclick: () => { S.rtab = k; render(); } }, l);
    const content = S.rtab === "ing"
      ? h("div", { class: "ings" }, r.ingredients.map((g) => h("div", { class: "ing-group" }, g.group ? h("span", { class: "eyebrow" }, g.group) : null,
          g.items.map((it, j) => { const key = (g.group || "") + j + it.name;
            const pots = Guide.potsFor(it, null, f), mine = Guide.potsFor(it, S.fridge || [], f);
            const alts0 = Guide.subsFor(it.orig || it.name), alts = pots.length || alts0 ? [...pots.map((p) => p.text.replace(/^≈ /, "") + (p.tip ? " (" + p.tip + ")" : "")), ...(alts0 || [])] : null;
            return h("div", { class: "ing-wrap" },
              h("button", { class: "ing" + (checked.has(key) ? " done" : ""), onclick: (e) => { if (checked.has(key)) checked.delete(key); else checked.add(key); e.currentTarget.classList.toggle("done"); } },
                h("span", { class: "box" }, svg(ICON.check)), h("span", { class: "name" }, it.name, it.note ? h("small", null, it.note) : null, mine.length ? h("small", { class: "pot" }, T("ou {0}", mine[0].text)) : null),
                h("span", { class: "qty num" + (f !== 1 ? " scaled" : "") }, scaleDisp(it.qty, it.unit, f))),
              alts ? h("details", { class: "alt" }, h("summary", { "aria-label": T("Remplacer {0}", it.name.split(/[,(]/)[0].trim()), title: T("Remplacer") }, svg(ICON.swap)),
                h("ul", null, alts.map((a) => h("li", null, a)))) : null); }))),
          h("p", { class: "muted small hint" }, T("Touche un ingrédient pour le cocher quand il est prêt.")))
      : comic(r);
    const diffNames = ["", T("Facile"), T("Moyen"), T("Difficile")];
    const stopsTxt = stops === 1 ? T("1 arrêt") : T("{0} arrêts", stops);
    const stepRegTxt = T(machineSteps > 1 ? "{0} réglages enchaînés" : "{0} réglage", machineSteps);
    return [
      h("div", { class: "hero" }, cover(all, true, true), h("span", { class: "shade" }),
        h("button", { class: "round backbtn", "aria-label": T("Retour"), onclick: () => history.length > 1 ? history.back() : (location.hash = "#recettes") }, svg(ICON.back)), favBtn,
        h("div", { class: "hero-txt" }, h("span", { class: "eyebrow light" }, [TL(r.theme), TL(r.cuisine), TL(r.plat)].filter(Boolean).join(" · ")), h("h1", null, r.title))),
      h("div", { class: "facts" },
        h("div", { class: "fact" }, svg(ICON.clock), h("b", { class: "num" }, minutes(r.totalMinutes) || "—"), h("span", null, T("au total"))),
        h("div", { class: "fact people" }, svg(ICON.users),
          r.servings ? h("div", { class: "ps" }, h("button", { "aria-label": T("Une personne de moins"), onclick: () => setPeople(people - 1) }, "−"), h("b", { class: "num" }, people), h("button", { "aria-label": T("Une personne de plus"), onclick: () => setPeople(people + 1) }, "+")) : h("b", null, "—"),
          h("span", null, T("personnes"))),
        h("div", { class: "fact" }, svg(ICON.gauge), h("b", null, diffNames[r.difficulty] || "—"), h("span", null, T("difficulté")))),
      h("div", { class: "autonomy" + (stops <= 2 ? " good" : "") }, h("span", { class: "big num" }, stops),
        h("div", null, h("b", null, stops === 0 ? T("Le robot fait tout seul") : T("{0} pour toi, le reste tout seul", stopsTxt)),
          h("p", { class: "muted small" }, T("{0}, il sonne quand c'est à toi.", stepRegTxt)))),
      r.hotBlend ? h("p", { class: "note" }, T("Cette recette mixe un contenu chaud : tu l'autoriseras une fois au lancement.")) : null,
      (() => { const n = toReview(r).length; return n ? h("p", { class: "note" }, n > 1 ? T("{0} réglages importés à vérifier : tu les confirmeras au premier lancement, une fois pour cette recette. ", n) : T("1 réglage importé à vérifier : tu le confirmeras au premier lancement, une fois pour cette recette. "),
        api.token ? h("button", { class: "link", onclick: async () => { try { await api.post("/api/reviews/forget", { id: r.id }); toast(T("Réglages à revérifier au prochain lancement")); } catch (e) { if (e.auth) pairSheet(); else toast(e.message); } } }, T("Revérifier les réglages")) : null) : null; })(),
      (() => { const iss = Courses.dietIssues(r, S.diet); return iss.length ? h("div", { class: "note warn" },
        h("b", null, T("Ne convient pas à ton régime ({0}) : ", dietLabel())),
        iss.map((x) => { const alts = Guide.subsFor(x.item.orig || x.item.name); return h("span", null, x.item.name + (alts ? T(" → remplace par {0}", alts[0]) : "") + ". "); })) : null; })(),
      (() => { const se = Courses.seasonOf(all); return se.ok ? h("p", { class: "note good" }, T("De saison : {0}.", se.in.map(TL).join(", "))) : se.out.length ? h("p", { class: "note" }, T("Hors saison : {0} (conserve ou surgelé, ça va).", se.out.map(TL).join(", "))) : null; })(),
      r.nutrition && S.settings.nutrition.kcal && !Courses.isBatchKcal(all) ? h("p", { class: "muted small" }, T("Une portion ≈ {0} % de ton objectif du jour ({1} kcal)", Math.round(100 * r.nutrition.kcal / S.settings.nutrition.kcal), S.settings.nutrition.kcal) + (S.settings.nutrition.protein ? T(" et {0} % de tes protéines.", Math.round(100 * r.nutrition.proteines / S.settings.nutrition.protein)) : ".")) : null,
      String(id).startsWith("user-") ? h("div", { class: "btn-row" }, h("button", { class: "btn ghost", onclick: () => { S.draft = { id, title: rRaw.origTitle || rRaw.title, servings: rRaw.servings, totalMinutes: rRaw.totalMinutes, ingredients: rRaw.ingredients.flatMap((g) => g.items).map((it) => Object.assign({}, it, { name: it.orig || it.name })), steps: rRaw.steps.map((s) => ({ text: s.orig || s.text, machine: s.machine || null, needsReview: !!(s.machine && s.needsReview) })) }; location.hash = "#creer"; } }, T("Modifier")),
        h("button", { class: "btn danger", onclick: () => openSheet(h("h2", null, T("Supprimer « {0} » ?", r.title)), h("p", { class: "muted" }, T("La recette sera effacée du robot.")),
          h("button", { class: "btn danger", onclick: async () => { try { await api.post("/api/recipes/delete", { id }); closeSheet(); await loadRecipes(); location.hash = "#recettes"; toast(T("Recette supprimée")); } catch (e) { toast(e.message); } } }, T("Supprimer")),
          h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler"))) }, T("Supprimer"))) : null,
      (() => { const c = Courses.recipeCost(r), e = c.euros * f; return c.coverage > .5 ? h("p", { class: "cost" }, svg(ICON.euro), T("≈ {0} pour {1} · {2} par personne", Courses.euro(e), people || "?", Courses.euro(e / (people || 1)))) : null; })(),
      readyBanner(r),
      h("div", { class: "btn-row" }, h("button", { class: "btn ghost small", onclick: () => readySheet(r) }, svg(ICON.clock), T("Prêt pour…")),
        h("button", { class: "btn ghost small", onclick: () => missingSheet(r) }, svg(ICON.swap), T("Il me manque…")),
        (rRaw.translated || (window.I18n && window.I18n.lang() !== "fr" && api.token && !String(id).startsWith("perso-") && !String(id).startsWith("monde-")))
          ? h("button", { class: "btn ghost small", onclick: async (ev) => {
              if (rRaw.translated) { S.showOrig = !S.showOrig; render(); return; }
              const b = ev.currentTarget; b.disabled = true; b.textContent = T("Traduction en cours…");
              try {
                const res = await api.post("/api/translate", { id, lang: window.I18n ? window.I18n.lang() : "en" });
                if (res && res.recipe) { S.full[id] = res.recipe; S.showOrig = false; }
                render();
              } catch (err) { b.disabled = false; b.textContent = T("Traduire la recette"); toast(err.message); }
            } }, svg(ICON.globe), rRaw.translated ? (S.showOrig ? T("Traduire la recette") : T("Voir en français")) : T("Traduire la recette"))
          : null),
      h("div", { class: "seg tabs-r", role: "tablist" }, tab("ing", T("Ingrédients · {0}", nIng)), tab("steps", T("En images"))),
      content,
      f !== 1 ? h("p", { class: "note" + (load > bowlMax ? " warn" : "") }, load > bowlMax
        ? T("Trop pour le bol : environ {0} kg d'ingrédients (2,2 kg maximum). Fais-le en deux fois.", fmtNum(load / 1000))
        : T("Quantités ajustées pour {0} personnes (×{1}). Le robot pèsera les nouvelles quantités ; les temps de cuisson restent ceux de la recette — goûte et prolonge si besoin.", people, fmtNum(f))) : null,
      r.nutrition ? h("div", { class: "nutri" }, svg(ICON.heartbeat),
        h("div", null, h("b", { class: "num" }, r.nutrition.kcal + " kcal"), h("span", null, Courses.isBatchKcal(all) ? T("pour la recette entière") : T("par portion"))),
        h("div", null, h("b", { class: "num" }, r.nutrition.proteines + " g"), h("span", null, T("protéines"))),
        h("div", null, h("b", { class: "num" }, r.nutrition.glucides + " g"), h("span", null, T("glucides"))),
        h("div", null, h("b", { class: "num" }, r.nutrition.lipides + " g"), h("span", null, T("lipides")))) : null,
      r.notes ? h("div", { class: "upnext" }, h("span", { class: "eyebrow" }, T("Astuce")), h("p", null, r.notes)) : null,
      notesBlock(r),
      h("button", { class: "btn ghost", onclick: helpSheet }, T("Un problème avec cette recette ?")),
      r.imageCredit ? h("p", { class: "credit" }, T("Photo : {0}", r.imageCredit)) : null,
      h("div", { class: "cta-bar" }, h("div", { class: "inner two" },
        h("button", { class: "btn ghost big", onclick: () => (location.hash = "#guide/" + encodeURIComponent(id) + "/0") }, svg(ICON.steps), T("Pas à pas")),
        h("button", { class: "btn primary big", onclick: () => startFlow(r) }, svg(ICON.play), T("Lancer")))),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ explications d'une étape (pas à pas, BD, cuisson)
  // ce que l'utilisateur doit faire / toucher, en clair
  function todo(r, i) {
    const s = r.steps[i], first = r.steps.findIndex((x) => x.machine);
    if (s.stop === "end") return T("C'est hors du robot : fais-le toi-même.");
    if (!s.machine) {
      if (i < first) return T("Prépare ça avant de lancer le robot.");
      if (s.stop === "add") return T("Le robot s'arrête et sonne. Ouvre le couvercle, ajoute, referme : il repart tout seul (ou touche « C'est ajouté » sur le téléphone).");
      return T("Le robot s'arrête et sonne. Fais-le, puis touche « C'est fait » sur le téléphone.");
    }
    const w = s.weigh ? T(" Verse doucement : la balance pèse ({0} g) et le téléphone te dit quand c'est bon.", s.weigh.grams) : "";
    if (i === first) return T("Mets les ingrédients dans le bol et ferme le couvercle.{0} Puis touche « Lancer » sur le téléphone : le robot démarre tout seul, tu n'appuies sur rien d'autre.", w);
    if (s.stop === "add") return T("Le robot s'arrête et sonne. Ouvre le couvercle, ajoute les ingrédients, referme.{0} Il repart tout seul après 5 secondes.", w);
    if (s.stop === "hand") return T("Le robot s'arrête : fais l'action, puis touche « C'est fait ».");
    return T("Rien à faire : le robot enchaîne tout seul.");
  }
  function ingChips(r, s) {
    const its = Guide.stepIngredients(r, s);
    const f = factorOf(r);
    return its.length ? h("div", { class: "need" }, its.map((it) => h("span", null, h("b", null, it.name), [it.qty, it.unit].filter(Boolean).length ? " " + scaleDisp(it.qty, it.unit, f) : "", (() => { const m = Guide.potsFor(it, S.fridge || [], f); return m.length ? h("small", { class: "pot" }, " " + T("ou {0}", m[0].text)) : null; })()))) : null;
  }
  // la recette en BD : une case par étape (dessin + bulle)
  function comic(r) {
    return h("div", { class: "comic" }, r.steps.map((s, i) => {
      const sc = Guide.scene(s, r);
      return h("figure", { class: "panel " + sc.who },
        h("div", { class: "ph-head" }, h("span", { class: "pn num" }, T("Étape {0}", i + 1)),
          h("span", { class: "who" }, sc.who === "robot" ? T("LE ROBOT") : T("À TOI"))),
        h("div", { class: "ill", html: Guide.sceneSvg(sc.kind, sc.info) }),
        h("figcaption", { class: "bubble" }, Guide.plain(s.text)),
        ingChips(r, s),
        s.machine ? h("span", { class: "plain" }, Guide.describe(s.machine)) : null,
        !s.machine && timerOf(s.text) ? h("div", { class: "ptimer" }, timerButton(T("{0} · étape {1}", r.title.slice(0, 24), i + 1), timerOf(s.text))) : null);
    }));
  }

  // ------------------------------------------------------------------ PAS À PAS : un écran par étape
  async function pageGuide(id, n) {
    let rRaw = S.full[id];
    if (!rRaw) rRaw = (await prefetch(id)) || (S.full[id] = await api.get("/api/recipes/" + encodeURIComponent(id)));
    const r = recipeView(rRaw);
    const N = r.steps.length, i = Math.max(0, Math.min(N - 1, n | 0)), s = r.steps[i];
    const sc = Guide.scene(s, r);
    const go = (k) => { location.replace("#guide/" + encodeURIComponent(id) + "/" + k); };
    // « ajoute, puis le robot cuit » : c'est d'abord à toi (le schéma dit « Ajouter »)
    const youFirst = sc.who === "robot" && s.stop === "add";
    const card = h("div", { class: "gstep " + (youFirst ? "toi" : sc.who) },
      S.settings.kid && adultNeeded(s) ? h("p", { class: "note warn kidwarn" }, T("Avec un adulte : cette étape chauffe ou coupe.")) : null,
      h("div", { class: "ill big", html: Guide.sceneSvg(sc.kind, sc.info) }),
      h("span", { class: "who" }, youFirst ? T("À toi, puis le robot") : sc.who === "robot" ? T("Le robot travaille") : T("À toi de jouer")),
      h("p", { class: "gtext" }, Guide.plain(s.text)),
      // les ingrédients à ajouter et le réglage du robot sont déjà écrits à côté du schéma : pas de doublon
      ingChips(r, s) ? h("div", { class: "gsec" }, h("span", { class: "eyebrow" }, T("Il te faut")), ingChips(r, s)) : null,
      h("div", { class: "gsec todo" }, h("span", { class: "eyebrow" }, T("Ce que tu fais")), h("p", null, todo(r, i)),
        !s.machine ? timerButton(T("{0} · étape {1}", r.title.slice(0, 24), i + 1), timerOf(s.text)) : null));
    const spoken = () => Guide.plain(s.text) + ". " + (s.machine ? Guide.describe(s.machine) + " " : "") + todo(r, i);
    if (V.on && S.lastSpoken !== id + ":" + i) { S.lastSpoken = id + ":" + i; setTimeout(() => say(spoken()), 300); }
    const voice = voiceButtons({ next: () => i < N - 1 && go(i + 1), prev: () => i > 0 && go(i - 1), repeat: () => say(spoken()) }, spoken);
    // pas de geste de glissement (choix produit) : on avance avec les gros boutons ou la voix
    return [
      h("header", { class: "gtop" },
        h("button", { class: "round flat", "aria-label": T("Fermer"), onclick: () => (location.hash = "#recette/" + encodeURIComponent(id)) }, svg(ICON.x)), voice,
        h("div", { class: "gt" }, h("span", { class: "eyebrow" }, T("Étape {0} sur {1}", i + 1, N)), h("b", null, r.title))),
      h("div", { class: "timeline" }, r.steps.map((_, k) => h("i", { class: k < i ? "d" : k === i ? "c" : "" }))),
      rRaw.translated ? h("button", { class: "btn ghost", style: "margin-bottom:10px", onclick: () => { S.showOrig = !S.showOrig; render(); } }, svg(ICON.globe), S.showOrig ? T("Traduire la recette") : T("Voir en français")) : null,
      card,
      h("div", { class: "cta-bar" }, h("div", { class: "inner two" },
        h("button", { class: "btn ghost big", disabled: i === 0, onclick: () => go(i - 1) }, svg(ICON.prev), T("Précédent")),
        i < N - 1 ? h("button", { class: "btn primary big", onclick: () => go(i + 1) }, T("Suivant"), svg(ICON.next))
                  : h("button", { class: "btn primary big", onclick: () => startFlow(r) }, svg(ICON.play), T("Lancer")))),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ J'AI ENVIE DE…
  // compris en langage courant : ingrédients (fautes de frappe corrigées), « sans … », durée, cuisine, type de plat, envies
  function wishCard(x) {
    const c = recipeCard(x.r);
    c.querySelector(".ct").append(h("span", { class: "why" },
      x.has.map((w) => h("span", { class: "ok" }, w)), x.missing.map((w) => h("span", { class: "no" }, T("sans {0} ", w)))));
    return c;
  }
  function pageEnvie() {
    const q = h("input", { type: "search", enterkeyhint: "search", value: S.wish || "", placeholder: T("« j'ai du poulet et du riz », « léger sans porc en 20 min »…"), id: "wish-q", "aria-label": T("De quoi as-tu envie ?") });
    const out = h("div", { class: "wish-out" });
    const IDEAS = ["J'ai du poulet et du riz", "Rapide et léger", "Un dessert au chocolat", "Pâtes au fromage en 20 min", "Végé épicé", "Soupe réconfortante", "Poisson sans gluten", "Asiatique sans porc", "Pour les enfants", "Le robot fait tout"];
    const ideas = h("div", { class: "chips wrap wish-ideas" }, IDEAS.map((key) => { const label = T(key); return h("button", { class: "chip", onclick: () => { q.value = label; more.full = more.part = false; run(); } }, label); }));
    const more = { full: false, part: false };   // 12 idées d'abord, le reste en un appui
    const grid = (list, n, key) => [h("div", { class: "grid" }, list.slice(0, more[key] ? 40 : n).map(wishCard)),
      !more[key] && list.length > n ? h("button", { class: "btn ghost more-btn", onclick: () => { more[key] = true; run(); } }, T("Voir les {0} autres", Math.min(list.length, 40) - n)) : null];
    function run() {
      S.wish = q.value;
      const t = q.value.trim();
      ideas.hidden = !!t;   // les idées toutes faites disparaissent dès qu'on cherche : les résultats montent
      if (!t) {
        fillEl(out, h("div", { class: "wish-help" }, h("b", null, T("Parle-lui normalement")),
          h("p", { class: "muted" }, T("Des ingrédients que tu as, une envie, un temps, une cuisine… Il comprend « sans porc », « en 20 minutes », « pour 6 », « léger », « épicé », « indien », « dessert », et corrige les fautes de frappe."))));
        return;
      }
      const res = Guide.wish(S.recipes, t), P = res.parsed;
      const full = res.list.filter((x) => x.full), part = res.list.filter((x) => !x.full);
      const chips = [...P.ings.map((g) => g.word), ...P.understood];
      fillEl(out, 
        chips.length ? h("div", { class: "understood", "aria-label": T("J'ai compris") }, h("span", { class: "muted small" }, T("J'ai compris :")), chips.map((c) => h("span", { class: "chip got" }, c))) : null,
        res.typos.length ? h("p", { class: "muted small" }, T("Corrigé : {0}", res.typos.join(", "))) : null,
        h("h2", { class: "num" }, res.list.length === 0 ? T("Aucune idée avec tout ça") : full.length ? T(full.length > 1 || (window.I18n && window.I18n.lang() !== "fr" && full.length !== 1) ? "{0} idées pour toi" : "{0} idée pour toi", full.length) : T("Rien qui contienne tout, mais…")),
        full.length ? grid(full, 12, "full") : null,
        part.length && res.asked > 1 ? h("h2", { class: "sub-h" }, T("Avec une partie de tes ingrédients · {0}", part.length)) : null,
        part.length && res.asked > 1 ? grid(part.slice(0, 24), 6, "part") : null,
        !res.list.length ? h("div", { class: "empty" }, h("b", null, T("Rien ne correspond")), h("span", null, T("Enlève une condition (durée, « sans … ») ou essaie un autre ingrédient."))) : null);
      Guide.observe(out);
    }
    q.addEventListener("input", () => { more.full = more.part = false; clearTimeout(pageEnvie.t); pageEnvie.t = setTimeout(run, 160); });
    q.addEventListener("keydown", (e) => { if (e.key === "Enter") q.blur(); });
    run();
    return [
      h("header", { class: "top sub" }, backBtn("#accueil"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Bae best bae cuisine")), h("h1", null, T("J'ai envie de…"))), robotChip()),
      h("label", { class: "search big" }, svg(ICON.spark), q),
      ideas,
      out,
    ];
  }

  // ------------------------------------------------------------------ MINUTEURS (four, repos, frigo…)
  // gardés dans le téléphone avec leur heure de fin : ils continuent même si la page est rechargée
  const TM = { list: (() => { try { return JSON.parse(store.get("timers") || "[]"); } catch (_) { return []; } })() };
  const saveTimers = () => store.set("timers", JSON.stringify(TM.list));
  const timersEl = h("div", { class: "timers", role: "region", "aria-label": T("Minuteurs") });   // pas de live : le décompte changerait chaque seconde
  document.body.append(timersEl);
  // durée lisible dans un texte : « 25 min », « 1 h 30 », « 20 à 25 minutes » (on prend la plus longue)
  function timerOf(text) {
    const t = Guide.norm(text);
    let m = /(\d+)\s*h(?:eures?)?\s*(\d+)?/.exec(t), mins = 0;
    if (m && /\d+\s*h(eures?)?\b/.test(t)) mins = Number(m[1]) * 60 + (Number(m[2]) || 0);
    const r = /(\d+)\s*(?:a|-|à)\s*(\d+)\s*(?:min|minutes)\b/.exec(t), s = /(\d+)\s*(?:min|minutes|mn)\b/.exec(t);
    if (r) mins = Math.max(mins, Number(r[2])); else if (s) mins = Math.max(mins, Number(s[1]));
    return mins > 0 && mins <= 24 * 60 ? mins : 0;
  }
  function startTimer(label, mins) {
    TM.list.push({ id: Date.now() + "" + Math.random(), label, end: Date.now() + mins * 60000, total: mins * 60000 });
    saveTimers(); drawTimers(); toast(T("Minuteur lancé : {0} ({1})", label, minutes(mins)));
  }
  function timerButton(label, mins) {
    return mins ? h("button", { class: "timer-btn", onclick: (e) => { e.stopPropagation(); startTimer(label, mins); } }, svg(ICON.clock), T("Minuteur {0}", minutes(mins))) : null;
  }
  function drawTimers() {
    fillEl(timersEl, ...TM.list.map((t) => {
      const left = t.end - Date.now(), done = left <= 0;
      return h("div", { class: "tmr" + (done ? " done" : "") },
        h("span", { class: "tl" }, t.label), h("b", { class: "num", "data-tm": t.id }, done ? T("Terminé") : clock(left)),
        done ? null : h("button", { "aria-label": T("Une minute de plus"), onclick: () => { t.end += 60000; saveTimers(); drawTimers(); } }, "+1"),
        h("button", { "aria-label": done ? T("OK") : T("Arrêter le minuteur"), onclick: () => { TM.list = TM.list.filter((x) => x !== t); saveTimers(); drawTimers(); } }, done ? T("OK") : svg(ICON.x)));
    }));
    timersEl.hidden = !TM.list.length;
  }
  setInterval(() => {
    for (const t of TM.list) {
      const left = t.end - Date.now(), el = timersEl.querySelector('[data-tm="' + t.id + '"]');
      if (left <= 0 && !t.rung) { t.rung = true; saveTimers(); beep(5); say(T("Minuteur terminé : {0}", t.label)); drawTimers(); toast(T("{0} : c'est l'heure", t.label)); }
      else if (el && left > 0) el.textContent = clock(left);
    }
  }, 1000);

  // ------------------------------------------------------------------ VOIX : lecture à voix haute + commandes
  // Lecture : fonctionne partout (iPhone compris). Commandes vocales : il faut que le navigateur ait la reconnaissance
  // vocale ET une connexion sécurisée (https) — l'iPhone la refuse sur http://IP ; elle est prévue sur le robot.
  const V = { on: store.get("voice") === "1", rec: null, listening: false, handlers: null };
  function say(text) {
    if (!V.on || !("speechSynthesis" in window) || !text) return;
    try {
      speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(String(text).replace(/\s*\([^)]*\)/g, ""));
      u.lang = LOC(); u.rate = 1;
      const prefix = window.I18n ? window.I18n.lang() : "fr";
      const v = speechSynthesis.getVoices().find((x) => (x.lang || "").toLowerCase().startsWith(prefix)); if (v) u.voice = v;
      speechSynthesis.speak(u);
    } catch (_) {}
  }
  function voiceButtons(handlers, readNow) {
    V.handlers = handlers;
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
    const readBtn = h("button", { class: "vbtn" + (V.on ? " on" : ""), "aria-pressed": String(V.on), onclick: () => {
      V.on = !V.on; store.set("voice", V.on ? "1" : "0"); readBtn.classList.toggle("on", V.on); readBtn.setAttribute("aria-pressed", String(V.on));
      if (V.on) { say(T("Lecture à voix haute activée.")); if (readNow) setTimeout(() => say(readNow()), 1200); } else if ("speechSynthesis" in window) speechSynthesis.cancel();
    } }, svg(ICON.speaker), T("Voix"));
    const micBtn = h("button", { class: "vbtn" + (V.listening ? " on" : ""), onclick: () => {
      if (!SR || !window.isSecureContext) { toast(T("Commandes vocales : impossible ici (il faut une connexion sécurisée). Prévu sur le robot ; la lecture à voix haute, elle, marche.")); return; }
      if (V.listening) { V.listening = false; try { V.rec.stop(); } catch (_) {} micBtn.classList.remove("on"); return; }
      V.rec = new SR(); V.rec.lang = LOC(); V.rec.continuous = true; V.rec.interimResults = false;
      V.rec.onresult = (e) => { const said = Guide.norm(e.results[e.results.length - 1][0].transcript); voiceCommand(said); };
      V.rec.onend = () => { if (V.listening) try { V.rec.start(); } catch (_) {} };
      V.listening = true; micBtn.classList.add("on"); try { V.rec.start(); } catch (_) {}
      toast(T("Je t'écoute : « suivant », « précédent », « répète », « pause », « c'est ajouté », « minuteur 10 minutes »"));
    } }, svg(ICON.mic), T("Commandes"));
    return h("div", { class: "vrow" }, readBtn, micBtn);
  }
  function voiceCommand(said) {
    const H = V.handlers || {};
    if (/suivant|apres|ensuite|next|weiter|nachste/.test(said) && H.next) return H.next();
    if (/precedent|retour|avant|previous|prev|back|zuruck|vorher/.test(said) && H.prev) return H.prev();
    if (/repete|relis|redis|encore|repeat|again|wiederhol/.test(said) && H.repeat) return H.repeat();
    if (/c.?est ajoute|ajoute|c.?est fait|c.?est bon|termine|\badded\b|\bdone\b|fertig|hinzugefugt/.test(said)) return control("added")();
    if (/\bpause\b/.test(said)) return control("pause")();
    if (/reprend|continue|resume/.test(said)) return control("resume")();
    const m = /(?:minuteur|timer)\s*(?:de\s*|for\s*|fur\s*)?(\d+)/.exec(said); if (m) return startTimer(T("Minuteur"), Number(m[1]));
    // « stop » : jamais d'arrêt du moteur à la voix sans confirmation à l'écran
    if (/\bstop\b|arrete|stopp/.test(said)) return confirmStop();
  }

  // ------------------------------------------------------------------ PROPORTIONS
  const fmtNum = (x) => x >= 100 ? String(Math.round(x / 5) * 5) : x >= 10 ? String(Math.round(x)) : dec(String(Math.round(x * 10) / 10));
  const FRAC = { "0.25": "¼", "0.5": "½", "0.75": "¾", "0.33": "⅓", "0.3": "⅓", "0.66": "⅔", "0.7": "¾" };
  function niceQty(q) {
    if (q == null || q === "") return q;
    let t = dec(String(q).trim().replace(/(\d),(\d)/g, "$1.$2"));
    const sl = { "1/2": "½", "1/4": "¼", "3/4": "¾", "1/3": "⅓", "2/3": "⅔" }[t]; if (sl) return sl;
    const m = /^(\d*)(?:[.,](\d+))?$/.exec(t);
    if (m && m[2] !== undefined) { const frac = FRAC["0." + m[2]]; if (frac) return (m[1] && m[1] !== "0" ? m[1] : "") + frac; }
    return t;
  }
  function scaleQty(q, f) {
    if (!q || f === 1) return q;
    const s = String(q).replace(",", ".").trim(), fr = /^(\d+)\/(\d+)$/.exec(s), rg = /^([\d.]+)\s*(-|à|a)\s*([\d.]+)$/.exec(s);
    if (fr) return fmtNum(+fr[1] / +fr[2] * f);
    if (rg) return T("{0} à {1}", fmtNum(+rg[1] * f), fmtNum(+rg[3] * f));
    const n = parseFloat(s); return isNaN(n) ? q : fmtNum(n * f);
  }
  // quantité + unité à l'échelle : g → kg et ml/cl → l au-delà de 1 kg / 1 l, pièces arrondies au demi (jamais 0,4 œuf)
  function scaleDisp(qty, unit, f) {
    const u = String(unit || "").trim(), nu = Guide.norm(u);
    if (!qty) return u;   // ingrédient sans quantité (« sel », « poivre ») : l'unité seule, souvent vide
    const s = String(qty).replace(",", ".").trim(), n = /^[\d.]+$/.test(s) ? parseFloat(s) : NaN;
    if (!isNaN(n)) {
      const v = n * f, kg = (x, big) => { const r = Math.round(x / 1000 * 20) / 20; return dec(String(r)) + " " + big; };
      if ((nu === "g" || nu === "ml") && v >= 1000) return kg(v, nu === "g" ? "kg" : "l");
      if (nu === "cl" && v >= 100) return kg(v * 10, "l");
      if (nu === "") { const r = v < 1 ? Math.max(.5, Math.round(v * 2) / 2) : v < 10 ? Math.round(v * 2) / 2 : Math.round(v); return niceQty(dec(String(r))); }
    }
    return [niceQty(scaleQty(qty, f)), u].filter(Boolean).join(" ");
  }
  const factorOf = (r) => { const want = S.scaleBy && S.scaleBy[r.id]; return want && r.servings ? want / r.servings : 1; };
  function bowlLoad(r, f) {
    let g = 0;
    for (const gr of r.ingredients || []) for (const it of gr.items) {
      const q = parseFloat(String(it.qty).replace(",", ".")) || 0, u = Guide.norm(it.unit || "");
      g += u === "kg" || u === "l" ? q * 1000 : u === "g" || u === "ml" ? q : u === "cl" ? q * 10 : 0;
    }
    return g * f;
  }

  // ------------------------------------------------------------------ NOTES ET HISTORIQUE
  S.notes = {};
  async function loadNotes() { if (!api.token) return; try { S.notes = (await api.get("/api/notes")).notes || {}; } catch (_) {} }
  const noteOf = (id) => S.notes[id] || { rating: 0, note: "", made: [] };
  function notesBlock(r) {
    const n = noteOf(r.id);
    const save = async (patch) => {
      try { const res = await api.post("/api/notes", Object.assign({ id: r.id }, patch)); S.notes[r.id] = res.note; return true; }
      catch (e) { if (e.auth) pairSheet(); else toast(e.message); return false; }
    };
    const stars = h("div", { class: "stars", role: "radiogroup", "aria-label": T("Ma note") }, [1, 2, 3, 4, 5].map((k) =>
      h("button", { role: "radio", "aria-checked": String(n.rating === k), "aria-label": T("{0} sur 5", k), class: k <= n.rating ? "on" : "", onclick: async () => { if (await save({ rating: n.rating === k ? 0 : k })) render(); } }, svg(ICON.star))));
    const ta = h("textarea", { id: "note-" + r.id, rows: 3, placeholder: T("Mes notes : « moins de sel », « 5 min de plus », « parfait avec du riz »…") }, n.note || "");
    ta.addEventListener("change", async () => { if (await save({ note: ta.value })) toast(T("Note enregistrée")); });
    const last = n.made.length ? new Date(n.made[n.made.length - 1]).toLocaleDateString(LOC(), { day: "numeric", month: "long" }) : "";
    return h("section", { class: "notes" },
      h("div", { class: "nh" }, h("h2", null, T("Mes notes")), stars),
      h("p", { class: "muted small" }, n.made.length ? T("Faite {0} fois · dernière fois le {1}", n.made.length, last) : T("Jamais faite pour l'instant."),
        " ", h("button", { class: "link", onclick: async () => { if (await save({ made: true })) { toast(T("Ajoutée à l'historique")); render(); } } }, T("Je l'ai faite"))),
      ta);
  }
  const recentlyMade = () => Object.entries(S.notes).filter(([id, n]) => n.made && n.made.length && S.byId.has(id))
    .sort((a, b) => b[1].made[b[1].made.length - 1].localeCompare(a[1].made[a[1].made.length - 1])).map(([id]) => S.byId.get(id));
  const topRated = () => Object.entries(S.notes).filter(([id, n]) => n.rating >= 4 && S.byId.has(id)).sort((a, b) => b[1].rating - a[1].rating).map(([id]) => S.byId.get(id));

  // ------------------------------------------------------------------ MON FRIGO
  // placard (on l'a toujours) et herbes fraîches (facultatives) : ne comptent pas comme « il manque »
  const PANTRY = /\b(sel|poivre|huile|eau|sucre|farine|epices?|bouillon|vinaigre|levure|cumin|paprika|curry|curcuma|cannelle|muscade|origan|thym|laurier|romarin|moutarde|sauce soja|concentre|maizena|fecule|bicarbonate|vanille|piment|herbes de provence|ail en poudre|gingembre moulu|coriandre moulue|glacons|matiere grasse|persil|ciboulette|coriandre|basilic|aneth|menthe|cerfeuil|estragon|herbes)\b/;
  const stemF = (w) => Guide.norm(w).replace(/[^a-z ]/g, " ").trim().replace(/(s|x)$/, "");
  function fridgeMatch(have, r) {
    const origs = r.ingOrig || r.ing || [], disps = r.ing || origs;
    const pairs = [];
    for (let i = 0; i < origs.length; i++) {
      const n = Guide.norm(origs[i]);
      if (n && !PANTRY.test(n)) {
        const rawLabel = String(disps[i] != null ? disps[i] : origs[i]).split(/[,(]/)[0].trim();
        pairs.push([n, rawLabel || Guide.norm(origs[i]).split(/[,(]/)[0].trim()]);
      }
    }
    if (!pairs.length) return null;
    const got = [], miss = [];
    for (const [n, label] of pairs) (have.some((hv) => n.includes(hv)) || Guide.potsFor({ name: n }, S.fridge || []).length ? got : miss).push(label);
    return got.length ? { got, miss } : null;
  }
  // Mon frigo : un frigo et un placard dessinés (les portes s'ouvrent au toucher), et dessous leur contenu rangé par
  // rayon. Chaque ingrédient va tout seul au bon endroit (sel → placard, poulet → frigo). La recherche propose les
  // ~2 500 ingrédients des recettes, mais on peut taper n'importe quoi. Ajouter / retirer ne reconstruit pas la page.
  const RAYONS = [
    // [zone, rayon, motif sur le nom normalisé] — l'ordre compte (lait de coco avant lait, thon en boîte avant thon…)
    ["placard", "Conserves et bocaux", /\b(lait de coco|creme de coco|conserve|en boite|boite de|concasse|coulis|concentre|pulpe de tomate|tomates? pelees|mais|haricots? rouges?|pois chiches|olives?|cornichons?|capres)\b/],
    ["placard", "Épices et assaisonnements", /\b(sel|poivre|epices?|cumin|paprika|curry|curcuma|cannelle|muscade|origan|laurier|herbes de provence|piment|vanille|bouillon|cube|garam|ras el hanout|cardamome|clous? de girofle|anis|safran|fenugrec|sumac|levure|bicarbonate|gelatine|agar)\b/],
    ["placard", "Huiles, vinaigres, sauces", /\b(huile|vinaigre|sauce|ketchup|mayonnaise|moutarde|tahini|nuoc|worcestershire|tabasco|harissa|pesto|miso)\b/],
    ["placard", "Sucré", /\b(sucre|cassonade|chocolat|cacao|miel|confiture|sirop|pate a tartiner|biscuits?|speculoos|caramel|nougat|pralin|chamallows?|guimauves?|bonbons?|meringues?|cookies?|pepites)\b/],
    ["placard", "Fruits secs et graines", /\b(amandes?|noix|noisettes?|pignons?|raisins secs|graines?|sesame|cacahuetes?|pistaches?|dattes?|abricots secs|pruneaux|coco rapee|lin|chia)\b/],
    ["placard", "Féculents et farines", /\b(riz|pates|spaghetti|tagliatelles?|penne|fusilli|macaroni|lasagnes?|nouilles|vermicelles?|semoule|quinoa|boulgour|polenta|farine|maizena|fecule|chapelure|lentilles|pois casses|haricots? secs|flocons|avoine|pain|biscottes?|tortillas?|couscous|ble)\b/],
    ["placard", "Légumes de garde", /\b(pommes? de terre|patates?|oignons?|echalotes?|ail|gousses?)\b/],
    ["frigo", "Viandes et poissons", /\b(poulet|dinde|boeuf|veau|porc|agneau|viande|hache|saucisses?|lardons?|jambon|bacon|chorizo|canard|escalopes?|steaks?|saumon|poisson|cabillaud|truite|thon|crevettes?|gambas|colin|merlu|moules?|calamars?|filets?|cuisses?|blancs? de|magret|rotis?|merguez|anchois|sardines?|haddock|lieu)\b/],
    ["frigo", "Œufs et laitiers", /\b(oeufs?|jaunes?|lait|creme|beurre|fromage|yaourts?|emmental|comte|gruyere|parmesan|mozzarella|feta|chevre|ricotta|mascarpone|skyr|cheddar|brie|camembert|raclette|roquefort|reblochon|burrata|halloumi|kefir|petits? suisses?|faisselle)\b/],
    ["frigo", "Fruits et légumes", /\b(tomates?|carottes?|courgettes?|poivrons?|aubergines?|concombres?|salade|laitue|epinards?|choux?|brocolis?|chou-fleur|poireaux?|celeri|champignons?|haricots? verts|petits pois|asperges?|radis|betteraves?|navets?|panais|potirons?|courges?|potimarron|butternut|fenouil|artichauts?|avocats?|citrons?|oranges?|pommes?|poires?|bananes?|fraises?|framboises?|myrtilles?|cerises?|peches?|abricots?|kiwis?|mangues?|ananas|raisins?|melons?|pasteque|grenade|figues?|persil|ciboulette|coriandre|basilic|menthe|aneth|cerfeuil|estragon|thym|romarin|ciboules?|gingembre|citronnelle|roquette|mache|cresson|blettes?|endives?|edamame|pousses?|germes?)\b/],
    ["frigo", "Boissons", /\b(jus|biere|vin|cidre|soda|limonade|eau gazeuse|smoothie)\b/],
  ];
  const zoneOf = (w) => { const n = Guide.norm(w); for (const [z, r, re] of RAYONS) if (re.test(n)) return [z, r]; return ["frigo", "Restes et divers"]; };
  // vocabulaire : les ingrédients des recettes, nettoyés (« poivre, noir, moulu » → « Poivre »), du plus courant au plus rare
  function fridgeVocab() {
    if (S.frVocab) return S.frVocab;
    const cnt = new Map();
    for (const r of S.recipes) for (const x of (r.ingOrig || r.ing || [])) {
      let w = String(x).replace(/[’`]/g, "'").split(/[,(]/)[0].replace(/^(brins?|gousses?|feuilles?|pincées?|tranches?|morceaux?|bâtons?|cuillères?|sachets?|zestes?) (de |d')/i, "").trim();
      if (w.length < 2 || w.length > 34 || /^(eau|glaçons?)$/i.test(w)) continue;
      w = w[0].toUpperCase() + w.slice(1);
      const k = stemF(w); const o = cnt.get(k); if (o) o.n++; else cnt.set(k, { w, n: 1 });
    }
    return (S.frVocab = [...new Set([...Guide.POTS.map((p) => p.pot), ...[...cnt.values()].sort((a, b) => b.n - a.n).map((o) => o.w)])]);
  }
  function pageFridge() {
    S.fridge = S.fridge || (() => { try { return JSON.parse(store.get("fridge") || "[]"); } catch (_) { return []; } })();
    S.frOpen = S.frOpen || "frigo";
    const save = () => { store.set("fridge", JSON.stringify(S.fridge)); clearTimeout(S.frT); S.frT = setTimeout(shareFridge, 700); };
    const add = (w) => {
      w = w.trim(); if (!w) return;
      const hit = fridgeVocab().find((v) => stemF(TL(v)) === stemF(w) || stemF(v) === stemF(w));
      const key = hit || (w[0].toUpperCase() + w.slice(1));
      if (S.fridge.some((x) => stemF(x) === stemF(key))) return toast(T("« {0} » y est déjà", TL(key)));
      S.fridge.push(key); save(); const [z, r] = zoneOf(key); S.frOpen = z;
      refresh(); toast(T("« {0} » rangé : {1}, {2}", TL(key), T(z === "frigo" ? "frigo" : "placard"), T(r).toLowerCase()));
    };
    const del = (w) => { S.fridge = S.fridge.filter((x) => x !== w); save(); refresh(); };
    const inp = h("input", { type: "text", enterkeyhint: "done", autocomplete: "off", autocapitalize: "sentences", placeholder: T("Ajouter : sel, poulet, reste de curry…"), id: "fridge-q", "aria-label": T("Ajouter un ingrédient") });
    const sugg = h("div", { class: "fr-sugg", role: "listbox", "aria-label": T("Suggestions") });
    const addTyped = () => { if (!inp.value.trim()) return; inp.value.split(/,| et | and | und /).forEach(add); inp.value = ""; fillEl(sugg); };
    inp.addEventListener("keydown", (e) => { if (e.key === "Enter") { addTyped(); inp.blur(); } });
    inp.addEventListener("input", () => {
      const q = stemF(inp.value); if (q.length < 2) return fillEl(sugg);
      const re = new RegExp("(^|\\s)" + q.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"));
      const got = fridgeVocab().filter((w) => (re.test(stemF(w)) || re.test(stemF(TL(w)))) && !S.fridge.some((x) => stemF(x) === stemF(w))).slice(0, 6);
      fillEl(sugg, got.map((w) => { const [z] = zoneOf(w);
        return h("button", { class: "chip", role: "option", onclick: () => { add(w); inp.value = ""; fillEl(sugg); } }, TL(w), h("span", { class: "fr-z " + z }, T(z === "frigo" ? "frigo" : "placard"))); }));
    });
    // les deux meubles dessinés : le meuble choisi a la porte ouverte
    const cabinet = (z) => {
      const n = S.fridge.filter((w) => zoneOf(w)[0] === z).length;
      const many = n > 1 || (n === 0 && window.I18n && window.I18n.lang() !== "fr");
      return h("button", { class: "cab " + z + (S.frOpen === z ? " open" : ""), "aria-expanded": String(S.frOpen === z), "aria-label": T(z === "frigo" ? "Frigo" : "Placard") + " : " + T(many ? "{0} produits" : "{0} produit", n),
        onclick: () => { S.frOpen = z; refresh(); } },
        h("span", { class: "cab-in" }, h("i"), h("i"), h("i"), h("b", { class: "num" }, n), h("small", null, T(many ? "produits" : "produit"))),
        h("span", { class: "cab-door" }, h("span", { class: "cab-h" }), h("span", { class: "cab-name" }, T(z === "frigo" ? "Frigo" : "Placard")), h("span", { class: "cab-n num" }, T(many ? "{0} produits" : "{0} produit", n))));
    };
    const cabs = h("div", { class: "cabs" });
    const content = h("section", { class: "fr-content", "aria-live": "polite" });
    const resBox = h("div", { class: "fr-res" });
    const eyebrow = h("span", { class: "eyebrow" });
    const card = (x) => { const c = recipeCard(x.r); c.querySelector(".ct").append(h("span", { class: "why" }, x.got.slice(0, 3).map((g) => h("span", { class: "ok" }, g)),
      x.miss.length ? h("span", { class: "no" }, T("il manque : {0}", x.miss.slice(0, 3).join(", "))) : null)); return c; };
    const lim = (list, key, n) => [h("div", { class: "grid" }, list.slice(0, S["fm" + key] ? 30 : n).map(card)),
      !S["fm" + key] && list.length > n ? h("button", { class: "btn ghost more-btn", onclick: () => { S["fm" + key] = true; refresh(); } }, T("Voir les {0} autres", Math.min(list.length, 30) - n)) : null];
    function refresh() {
      const fn = S.fridge.length, fmany = fn > 1;
      eyebrow.textContent = fn ? T("{0} chez toi", T(fmany ? "{0} produits" : "{0} produit", fn)) : T("Vide pour l'instant");
      fillEl(cabs, cabinet("frigo"), cabinet("placard"));
      // contenu du meuble ouvert, par rayon
      const z = S.frOpen, mine = S.fridge.filter((w) => zoneOf(w)[0] === z);
      const groups = new Map(); for (const w of mine) { const r = zoneOf(w)[1]; if (!groups.has(r)) groups.set(r, []); groups.get(r).push(w); }
      const order = RAYONS.filter(([zz]) => zz === z).map(([, r]) => r).concat("Restes et divers");
      fillEl(content,
        h("div", { class: "fr-ch" }, h("h2", null, T(z === "frigo" ? "Dans le frigo" : "Dans le placard")),
          mine.length > 1 ? h("button", { class: "link small", onclick: () => { S.fridge = S.fridge.filter((w) => zoneOf(w)[0] !== z); save(); refresh(); } }, T("Tout vider")) : null),
        !mine.length ? h("p", { class: "muted small" }, T(z === "frigo" ? "Vide. Ajoute ce que tu as : viande, laitages, légumes, restes…" : "Vide. Sel, épices, riz, pâtes, conserves : ce que tu as toujours sous la main.")) : null,
        order.filter((r) => groups.has(r)).map((r) => h("div", { class: "fr-ray" }, h("span", { class: "fr-rl" }, TL(r)),
          h("div", { class: "fr-items" }, groups.get(r).map((w) => h("button", { class: "fr-it", "aria-label": T("Retirer {0}", TL(w)), onclick: () => del(w) }, TL(w), svg(ICON.x)))))));
      // recettes possibles (sel, poivre, huile, épices sont toujours supposés là)
      const have = S.fridge.map(stemF).filter(Boolean), res = [];
      if (have.length) for (const r of S.recipes) {
        if (!/Plats|Soupes|Entrées|Accompagnements|Desserts|Gâteaux|Tartes/.test(r.plat || "")) continue;
        const m = fridgeMatch(have, r); if (!m) continue;
        if (m.got.length + m.miss.length < 3 || /^(emincer|faire|cuisson|preparer|hacher|mixer|creme fouettee)/.test(r.tN)) continue;
        if (have.length >= 2 && m.got.length < 2) continue;
        res.push({ r, got: m.got, miss: m.miss, score: m.got.length * 3 - m.miss.length * 1.6 + (m.miss.length === 0 ? 10 : 0) + (r.image ? 1 : 0) });
      }
      res.sort((x, y) => y.score - x.score);
      const all = res.filter((x) => !x.miss.length), few = res.filter((x) => x.miss.length && x.miss.length <= 2);
      fillEl(resBox,
        have.length && (all.length || !few.length) ? h("h2", null, all.length ? T("{0} avec ce que tu as", T(all.length > 1 ? "{0} recettes" : "{0} recette", all.length)) : T("Aucune recette avec seulement ça")) : null,
        all.length ? lim(all, "all", 12) : null,
        few.length ? h("h2", { class: all.length ? "sub-h" : "" }, T("Il manque 1 ou 2 choses · {0}", few.length)) : null,
        few.length ? lim(few, "few", 6) : null);
      setTimeout(() => Guide.observe(view), 0);
    }
    refresh();
    return [
      h("header", { class: "top sub" }, backBtn("#accueil"), h("div", { class: "left" }, eyebrow, h("h1", null, T("Mon frigo"))), robotChip()),
      cabs,
      h("div", { class: "fr-addw" }, h("div", { class: "fr-add" }, h("label", { class: "search big" }, svg(ICON.plus), inp), h("button", { class: "btn primary", onclick: addTyped }, T("Ranger"))), sugg),
      content,
      resBox,
    ];
  }

  // ------------------------------------------------------------------ RÉGLAGES PARTAGÉS (gardés par le robot)
  S.settings = { ntfy: { on: false, topic: "" }, nutrition: { kcal: 2000, dinnerShare: 35, protein: 0 }, kid: false };
  async function loadShared() {
    try { const d = S.settings; S.settings = (await api.get("/api/settings")).settings || d; if (!S.settings.nutrition) S.settings.nutrition = d.nutrition; adoptDiet(); } catch (_) {}
    try { const w = (await api.get("/api/week")).week; if (w) { S.week = Object.assign({}, S.week || {}, w); store.set("week", JSON.stringify(S.week)); } } catch (_) {}
    document.body.classList.toggle("kid", !!S.settings.kid);
    applyDiet();
  }
  // régime et aliments exclus : les mêmes sur le robot et tous les téléphones appairés ; sans jeton, ils restent dans ce téléphone
  function shareDiet() { if (api.token) api.post("/api/settings", { settings: { diet: S.diet || [], exclude: S.exclude || [] } }).then((r) => { if (r.settings) S.settings = r.settings; }).catch(() => {}); }
  // le frigo aussi est celui de la maison : rempli ici, il apparaît sur l'écran du robot (et l'inverse)
  function shareFridge() { if (api.token) api.post("/api/settings", { settings: { fridge: S.fridge || [] } }).then((r) => { if (r.settings) S.settings = r.settings; }).catch(() => {}); }
  function adoptDiet() {
    const st = S.settings || {};
    // première fois : le contenu de ce téléphone s'ajoute à celui de la maison, rien n'est perdu
    let mine = []; try { mine = JSON.parse(store.get("fridge") || "[]"); } catch (_) {}
    const house = Array.isArray(st.fridge) ? st.fridge : [], first = !store.get("frShared");
    S.fridge = first ? [...new Set([...house, ...mine])] : house;
    store.set("fridge", JSON.stringify(S.fridge));
    if (first && api.token) { store.set("frShared", "1"); if (S.fridge.length > house.length) shareFridge(); }
    if (Array.isArray(st.diet)) { S.diet = st.diet; store.set("diet", JSON.stringify(S.diet)); }
    if (Array.isArray(st.exclude)) { S.exclude = st.exclude; store.set("exclude", JSON.stringify(S.exclude)); }
    // première fois : ce téléphone avait déjà un régime, il devient celui de la maison
    if (!Array.isArray(st.diet) && !Array.isArray(st.exclude) && ((S.diet || []).length || (S.exclude || []).length)) shareDiet();
  }
  async function saveSettings(patch) {
    try { S.settings = (await api.post("/api/settings", { settings: patch })).settings; document.body.classList.toggle("kid", !!S.settings.kid); applyDiet(); return true; }
    catch (e) { if (e.auth) pairSheet(); else toast(e.message); return false; }
  }
  // Besoin calorique estimé : formule de Mifflin-St Jeor × activité (heures de sport par semaine) × objectif.
  function kcalFor(p) {
    if (!p || !p.sex || !(p.weight > 0 && p.height > 0 && p.age > 0)) return 0;
    const bmr = 10 * p.weight + 6.25 * p.height - 5 * p.age + (p.sex === "h" ? 5 : -161);
    const sp = +p.sport || 0, act = sp <= 0 ? 1.2 : sp <= 2 ? 1.375 : sp <= 5 ? 1.55 : sp <= 9 ? 1.725 : 1.9;
    const goal = p.goal === "perdre" ? 0.85 : p.goal === "prendre" ? 1.1 : 1;
    return Math.round(bmr * act * goal / 50) * 50;
  }
  const persons = () => (S.settings.nutrition.persons || []).filter((p) => kcalFor(p) > 0);
  const dinnerOf = (kcal) => Math.round(kcal * S.settings.nutrition.dinnerShare / 100);
  // dîner visé : celui de la personne au plus petit objectif (l'autre prend une plus grosse portion)
  const dinnerKcal = () => { const ps = persons(); return ps.length ? Math.min(...ps.map((p) => dinnerOf(kcalFor(p)))) : dinnerOf(S.settings.nutrition.kcal); };
  function portionAdvice() {
    const ps = persons(); if (ps.length < 2) return "";
    const d = ps.map((p) => dinnerOf(kcalFor(p))), lo = Math.min(...d), i = d.indexOf(Math.max(...d)), k = Math.round(d[i] / lo * 10) / 10;
    if (k < 1.1) return "";
    const ks = dec(String(k));
    if (ps[i].name) return T("{0} peut prendre une portion × {1}.", ps[i].name, ks);
    return i === 0 ? T("Toi, tu peux prendre une portion × {0}.", ks) : T("La 2e personne peut prendre une portion × {0}.", ks);
  }

  function pageProfile() {
    const n = S.settings.nutrition, ps = (n.persons && n.persons.length ? n.persons : [{ name: "", sex: "", age: 0, height: 0, weight: 0, sport: 0, goal: "garder" }]).map((p) => Object.assign({}, p));
    let saveT = null;
    const save = () => { clearTimeout(saveT); saveT = setTimeout(async () => {
      const k1 = kcalFor(ps[0]);
      if (await saveSettings({ nutrition: Object.assign({}, S.settings.nutrition, { persons: ps, kcal: k1 || S.settings.nutrition.kcal }) })) render();
    }, 400); };
    const setDiet = (id) => { const d = new Set(S.diet || []); if (d.has(id)) d.delete(id); else d.add(id); S.diet = [...d]; store.set("diet", JSON.stringify(S.diet)); shareDiet(); applyDiet(); render(); };
    const setEx = (list) => { S.exclude = [...new Set(list.map((x) => x.trim().toLowerCase()).filter(Boolean))].slice(0, 40); store.set("exclude", JSON.stringify(S.exclude)); shareDiet(); applyDiet(); render(); };
    const exIn = h("input", { id: "ex-in", enterkeyhint: "done", placeholder: T("Ex. : champignons, coriandre, kiwi…"), autocomplete: "off", "aria-label": T("Aliment à exclure") });
    const addEx = () => { if (exIn.value.trim()) setEx([...(S.exclude || []), ...exIn.value.split(/[,;]/)]); };
    exIn.addEventListener("keydown", (e) => { if (e.key === "Enter") addEx(); });
    const hidden = (S.all || []).length - S.recipes.length;
    // le choix s'affiche tout de suite ; l'enregistrement suit (400 ms plus tard)
    const seg = (id, val, opts, on, lab) => h("div", { class: "seg small", role: "radiogroup", id, "aria-label": lab || null }, opts.map(([v, l]) => h("button", { role: "radio", "aria-checked": String(val === v),
      onclick: (e) => { e.currentTarget.parentNode.querySelectorAll("button").forEach((b) => b.setAttribute("aria-checked", String(b === e.currentTarget))); on(v); } }, l)));
    const field = (id, label, val, min, max, suffix, on, ph) => {
      const inp = h("input", { type: "number", id, min, max, step: "any", value: val || "", inputmode: "decimal", placeholder: ph || "" });
      // vide = non renseigné (0), jamais la valeur minimale ; « 70,5 » illisible : on garde l'ancienne valeur
      inp.addEventListener("change", () => {
        if (inp.validity.badInput) { inp.value = val || ""; toast(T("Nombre non lu : écris 70.5 ou 70")); return; }
        const x = inp.value === "" ? 0 : Number(inp.value);
        on(x ? Math.round(Math.max(min, Math.min(max, x)) * 10) / 10 : 0);
      });
      return h("label", { class: "field", for: id }, h("span", null, label), h("span", { class: "fi" }, inp, suffix ? h("small", null, suffix) : null));
    };
    const personCard = (p, i) => {
      const k = kcalFor(p);
      return h("section", { class: "set person" },
        h("div", { class: "sheet-h" }, h("h2", null, i === 0 ? T("Moi") : T("Deuxième personne")),
          i === 1 ? h("button", { class: "link", onclick: () => { ps.splice(1, 1); save(); } }, T("Retirer")) : null),
        h("label", { class: "field", for: "p" + i + "-name" }, h("span", null, T("Prénom (facultatif)")),
          (() => { const x = h("input", { id: "p" + i + "-name", value: p.name || "", maxlength: "20", autocomplete: "off" }); x.addEventListener("change", () => { p.name = x.value; save(); }); return x; })()),
        seg("p" + i + "-sex", p.sex, [["f", T("Femme")], ["h", T("Homme")]], (v) => { p.sex = v; save(); }, T("Sexe")),
        h("div", { class: "fields" },
          field("p" + i + "-age", T("Âge"), p.age, 10, 100, T("ans"), (v) => { p.age = v; save(); }, "35"),
          field("p" + i + "-h", T("Taille"), p.height, 100, 230, T("cm"), (v) => { p.height = v; save(); }, "170"),
          field("p" + i + "-w", T("Poids"), p.weight, 25, 250, T("kg"), (v) => { p.weight = v; save(); }, "70"),
          field("p" + i + "-sport", T("Sport par semaine"), p.sport, 0, 30, T("h"), (v) => { p.sport = v; save(); }, "0")),
        h("span", { class: "eyebrow" }, T("Objectif")),
        seg("p" + i + "-goal", p.goal || "garder", [["perdre", T("Perdre")], ["garder", T("Garder")], ["prendre", T("Prendre")]], (v) => { p.goal = v; save(); }, T("Objectif")),
        k ? h("div", { class: "kcal-res" }, h("b", { class: "num" }, T("{0} kcal", k.toLocaleString(LOC()))), h("span", null, T("par jour · dîner ≈ {0} kcal", dinnerOf(k)))) : h("p", { class: "muted small" }, T("Choisis femme ou homme et remplis âge, taille et poids : le calcul s'affiche ici.")));
    };
    return [
      h("header", { class: "top sub" }, backBtn("#reglages"), h("div", { class: "left" }, h("h1", null, T("Mon profil"))), robotChip()),
      h("p", { class: "muted" }, T("Régime, aliments exclus et objectifs : appliqués partout (recettes, idées, semaine). ") + (hidden > 0 ? T("{0} recettes masquées.", hidden.toLocaleString(LOC())) : "")),
      h("section", { class: "set" }, h("h2", null, T("Régime")),
        h("div", { class: "chips wrap" }, Courses.DIETS.map((d) => h("button", { class: "chip", "aria-pressed": String((S.diet || []).includes(d.id)), onclick: () => setDiet(d.id) }, T(d.label))))),
      h("section", { class: "set" }, h("h2", null, T("Aliments que je ne mange pas, allergies")),
        h("div", { class: "searchbar" }, h("label", { class: "search" }, svg(ICON.plus), exIn), h("button", { class: "btn small", onclick: addEx }, T("Ajouter"))),
        (S.exclude || []).length ? h("div", { class: "chips wrap" }, S.exclude.map((x) => h("button", { class: "chip active", "aria-label": T("Retirer {0}", TL(x)), onclick: () => setEx(S.exclude.filter((y) => y !== x)) }, TL(x), svg(ICON.x)))) : null,
        h("span", { class: "eyebrow" }, T("Ajout rapide en un clic")),
        h("div", { class: "chips wrap" }, ["champignon", "coriandre", "fruits de mer", "piment", "fromage", "noix", "oignon", "olive"]
          .filter((x) => !(S.exclude || []).includes(x)).map((x) => h("button", { class: "chip", onclick: () => setEx([...(S.exclude || []), x]) }, TL(x))))),
      h("h2", null, T("Calories")),
      h("p", { class: "muted small" }, T("Estimation (Mifflin-St Jeor, selon ton sport). Pas un avis médical.")),
      ...ps.map(personCard),
      ps.length < 2 ? h("button", { class: "btn ghost", onclick: () => { ps.push({ name: "", sex: "", age: 0, height: 0, weight: 0, sport: 0, goal: "garder" }); save(); } }, svg(ICON.plus), T("Ajouter une deuxième personne")) : null,
      h("section", { class: "set" }, h("h2", null, T("Dîner")),
        h("div", { class: "fields" }, field("n-share", T("Part du dîner dans la journée"), n.dinnerShare, 15, 60, "%", (v) => saveSettings({ nutrition: Object.assign({}, n, { dinnerShare: v || 35 }) }).then((ok) => ok && render())),
          field("n-prot", T("Protéines par jour (vide = sans objectif)"), n.protein, 0, 300, "g", (v) => saveSettings({ nutrition: Object.assign({}, n, { protein: v }) }).then((ok) => ok && render()))),
        h("p", { class: "muted small" }, T("Dîners visés : ≈ {0} kcal par portion. {1}", dinnerKcal(), portionAdvice()))),
      h("div", { class: "cta-space" }),
    ];
  }

  const DON = "https://www.paypal.com/donate?business=rhaizapro%40gmail.com&currency_code=EUR";   // même lien que le projet APOST
  function pageSettings() {
    const st = S.settings, n = st.nutrition;
    const num = (id, label, val, min, max, step, key, suffix) => {
      const inp = h("input", { type: "number", id, min, max, step, value: val, inputmode: "numeric" });
      inp.addEventListener("change", async () => { if (await saveSettings({ nutrition: Object.assign({}, S.settings.nutrition, { [key]: Number(inp.value) }) })) { toast(T("Enregistré")); render(); } });
      return h("label", { class: "field", for: id }, h("span", null, label), h("span", { class: "fi" }, inp, h("small", null, suffix)));
    };
    const curLang = window.I18n ? window.I18n.raw() : "";
    const langs = [["", T("Auto (robot / navigateur)")], ["fr", "Français"], ["en", "English"], ["de", "Deutsch"]];
    // le robot ne donne le canal qu'aux téléphones appairés : sans lui, pas d'adresse tronquée
    const topic = st.ntfy.topic || "", url = topic ? "https://ntfy.sh/" + topic : "";
    return [
      h("header", { class: "top sub" }, backBtn("#accueil"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Bae best bae cuisine")), h("h1", null, T("Réglages"))), robotChip()),
      h("section", { class: "set" }, h("h2", null, T("Thème")),
        h("div", { class: "chips wrap" }, [["dark", T("Sombre")], ["light", T("Clair")], ["system", T("Comme le téléphone")]].map(([code, lbl]) =>
          h("button", { class: "chip", "aria-pressed": String((window.Theme ? window.Theme.choice() : "dark") === code), onclick: () => { if (window.Theme) window.Theme.set(code); render(); } }, lbl))),
        h("p", { class: "hint" }, T("Clair : plus lisible en plein jour et sur les écrans E-Ink. Mémorisé sur ce téléphone."))),
      h("section", { class: "set" }, h("h2", null, T("Langue · Language · Sprache")),
        h("div", { class: "chips wrap" }, langs.map(([code, lbl]) => h("button", { class: "chip", "aria-pressed": String(curLang === code),
          onclick: () => { if (window.I18n) window.I18n.setLang(code); render(); } }, lbl))),
        h("label", { class: "toggle", for: "tr-rec" }, h("input", { type: "checkbox", id: "tr-rec", checked: S.info ? S.info.translateRecipes !== false : true, onchange: async (e) => {
          const on = e.target.checked;
          if (S.info) S.info.translateRecipes = on;
          if (api.token) {
            try {
              const res = await api.post("/api/translate", { enabled: on });
              if (S.info) S.info.translateRecipes = res.translateRecipes;
              S.full = {};
              await loadRecipes();
              render();
            } catch (err) { toast(err.message); render(); }
          } else { toast(T("Appaire ce téléphone pour enregistrer ce réglage sur le robot.")); render(); }
        } }), h("span", null, h("b", null, T("Traduire les recettes (ingrédients et étapes). ")), h("span", { class: "muted" }, T("Traduit les titres, ingrédients et étapes des recettes en français vers la langue choisie."))))),
      h("section", { class: "set" }, h("h2", null, T("Alimentation")),
        h("a", { class: "week-card", href: "#profil" }, svg(ICON.shield), h("span", { class: "tx" }, h("b", null, T("Mon profil")),
          h("span", null, T("Régime : {0}", dietLabel()) + ((S.exclude || []).length ? T(" · {0} aliment(s) exclu(s)", S.exclude.length) : "") + T(" · dîner ≈ {0} kcal", dinnerKcal()))), svg(ICON.arrow))),
      h("section", { class: "set" }, h("h2", null, T("Mode enfant")),
        h("label", { class: "toggle", for: "kid" }, h("input", { type: "checkbox", id: "kid", checked: st.kid, onchange: async (e) => { if (await saveSettings({ kid: e.target.checked })) render(); } }),
          h("span", null, h("b", null, T("Activer le mode enfant. ")), h("span", { class: "muted" }, T("Recettes faciles, textes plus grands, « avec un adulte » sur les étapes qui chauffent ou coupent, badges à gagner."))))),
      h("section", { class: "set" }, h("h2", null, T("Alertes téléphone verrouillé")),
        h("label", { class: "toggle", for: "ntfy" }, h("input", { type: "checkbox", id: "ntfy", checked: st.ntfy.on, onchange: async (e) => { if (await saveSettings({ ntfy: { on: e.target.checked } })) render(); } }),
          h("span", null, h("b", null, T("Activer les alertes. ")), h("span", { class: "muted" }, T("« À toi : ajoute la crème », « C'est prêt », même téléphone en poche.")))),
        h("details", { class: "fold", open: st.ntfy.on && !!topic },
          h("summary", null, T("Installer et tester")),
          h("p", { class: "muted small" }, T("Service gratuit ntfy.sh, canal secret ; le message ne contient que le texte de l'alerte.")),
          h("ol", { class: "howto" },
            h("li", null, T("Installe l'appli gratuite « ntfy » (App Store).")),
            h("li", null, T("Dans ntfy : « + », puis abonne-toi au canal : "), h("code", { class: "sel" }, topic || T("(appaire d'abord ce téléphone)")), " ",
              h("button", { class: "link", onclick: async () => { try { await navigator.clipboard.writeText(st.ntfy.topic); toast(T("Canal copié")); } catch (_) { toast(T("Sélectionne le nom du canal pour le copier")); } } }, T("Copier"))),
            h("li", null, T("Autorise les notifications, puis touche « Envoyer un test »."))),
          h("div", { class: "btn-row" }, h("button", { class: "btn ghost", onclick: async () => { try { await api.post("/api/ntfy-test"); toast(T("Test envoyé")); } catch (e) { toast(e.message); } } }, T("Envoyer un test")),
            h("button", { class: "btn ghost", onclick: async () => { if (await saveSettings({ ntfy: { on: st.ntfy.on, newTopic: true } })) { toast(T("Nouveau canal : réabonne-toi dans ntfy")); render(); } } }, T("Changer de canal"))),
          url ? h("p", { class: "muted small" }, T("Adresse du canal : {0}", url))
            : h("p", { class: "muted small" }, T("Appaire ce téléphone pour voir le nom du canal. "), h("button", { class: "link", onclick: () => pairSheet() }, T("Appairer"))))),
      h("section", { class: "set" }, h("h2", null, T("Voix")), voiceButtons({}, null), h("p", { class: "muted small" }, T("Lecture à voix haute des étapes et des alertes (ce téléphone)."))),
      h("section", { class: "set" }, h("h2", null, T("Recettes et entretien")),
        h("div", { class: "rows" },
          h("a", { class: "row", href: "#creer" }, svg(ICON.plus), h("span", { class: "tx" }, h("b", null, T("Créer ou importer une recette"))), svg(ICON.arrow)),
          h("a", { class: "row", href: "#stats" }, svg(ICON.gauge), h("span", { class: "tx" }, h("b", null, T("Mes statistiques"))), svg(ICON.arrow)),
          h("a", { class: "row", href: "#nettoyage" }, svg(ICON.pot), h("span", { class: "tx" }, h("b", null, T("Nettoyer le robot")), h("span", null, T("pas à pas"))), svg(ICON.arrow)),
          h("a", { class: "row", href: "#journal" }, svg(ICON.steps), h("span", { class: "tx" }, h("b", null, T("Journal du robot")), h("span", null, T("actions, erreurs, export"))), svg(ICON.arrow)),
          reviewAsked() ? h("button", { class: "row", onclick: () => openSheet(h("h2", null, T("Revérifier tous les réglages ?")),
            h("p", { class: "muted" }, T("Les réglages importés (recettes Lidl, écrites pour le Monsieur Cuisine Connect) sont vérifiés une fois par recette. Ils seront tous redemandés au prochain lancement.")),
            h("button", { class: "btn danger", onclick: async () => { try { const res = await api.post("/api/reviews/forget", { all: true }); closeSheet(); toast(res.recipes ? T("Vérifications effacées ({0} recettes)", res.recipes) : T("Aucun réglage vérifié pour l'instant")); } catch (e) { closeSheet(); if (e.auth) pairSheet(); else toast(e.message); } } }, T("Revérifier")),
            h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler"))) }, svg(ICON.shield), h("span", { class: "tx" }, h("b", null, T("Revérifier les réglages importés")), h("span", null, T("redemander la vérification au lancement"))), svg(ICON.arrow)) : null,
          h("a", { class: "row", href: "https://github.com/rerem8433/adb_pilot", target: "_blank", rel: "noopener" }, svg(ICON.steps), h("span", { class: "tx" }, h("b", null, T("Gérer le robot depuis un PC")), h("span", null, T("ADB Pilot : installer, nettoyer, sauvegarder (Windows, Linux, macOS, Android)"))), svg(ICON.arrow)))),
      devicesSection(),
      exportSection(),
      updateSection(),
      h("section", { class: "set don" }, h("h2", null, T("Soutenir l'appli")),
        h("p", { class: "muted small" }, T("Bae best bae cuisine est gratuite, sans pub. Si elle te rend service, un petit don aide à la faire vivre.")),
        h("a", { class: "btn don-btn", href: DON, target: "_blank", rel: "noopener" }, svg(ICON.heart), T("Faire un don (PayPal)"))),
    ];
  }

  // ------------------------------------------------------------------ MISE À JOUR DEPUIS LE PC
  // L'APK compilé sur le PC est envoyé tel quel (corps brut, type APK : pas de multipart à découper sur le robot).
  // Le robot vérifie paquet, signature et version, puis attend un appui sur SON écran : rien ne se confirme d'ici.
  // XMLHttpRequest plutôt que fetch : seule façon de suivre la progression de l'envoi.
  const UPD_MAX = 64 * 1024 * 1024, UPD_TYPE = "application/vnd.android.package-archive";
  const UPD_BUSY = ["receiving", "waiting", "installing"];
  // Suivi gardé d'un rendu de la page à l'autre : envoi en cours (xhr, pct), dernier message, dernier état vu du robot
  // (« Installé » n'est annoncé que si le dernier état vu était « installing » et que le robot revient dans la nouvelle version).
  const UPD = { timer: 0, expect: null, last: null, el: null, bar: null, send: null, file: null, xhr: null, pct: 0, msg: ["", false] };
  function updateText(d) {
    if (!d) return ["", false];
    if (d.state === "receiving") return ["Un envoi est en cours de réception par le robot…", false];
    if (d.state === "waiting") return ["En attente de confirmation sur l'écran du robot : version " + d.version + " (versionCode " + d.versionCode + "), SHA-256 " +
      String(d.sha256 || "").slice(0, 16) + "… · encore " + clock(d.expiresInMs || 0) + ". Touche « Installer » sur le robot.", false];
    if (d.state === "installing") return ["Installation en cours sur le robot… (Bae redémarre ensuite, environ une minute)", false];
    if (d.state === "refused" || d.state === "expired") return ["Refusé : " + (d.reason || "envoi refusé"), true];
    return ["", false];
  }
  function updateShow(text, warn) {
    UPD.msg = [text, !!warn];
    const el = UPD.el; if (!el) return;
    el.textContent = text; el.hidden = !text; el.className = "note" + (warn ? " warn" : "");
  }
  function updateStop() { clearInterval(UPD.timer); UPD.timer = 0; }
  async function updatePoll() {
    if (!UPD.el || !UPD.el.isConnected) return updateStop();   // page quittée
    if (UPD.xhr) return;   // notre propre envoi : sa progression s'affiche
    let d = null;
    try { d = await api.get("/api/update"); } catch (e) {
      if (e.auth) { updateStop(); return updateShow("Appairage perdu : appaire de nouveau cet appareil.", true); }
      // robot injoignable : pendant l'installation, Bae redémarre (normal) ; sinon, Wi-Fi coupé — jamais « Installé » ici
      if (UPD.last === "installing") return updateShow("Installation en cours sur le robot… (Bae redémarre, reconnexion)", false);
      if (UPD.last === "waiting") return updateShow("Robot injoignable : vérifie le Wi-Fi. L'envoi attend toujours sur l'écran du robot.", true);
      return;
    }
    const last = UPD.last;
    UPD.last = d.state;
    if (last === "installing" && d.state === "idle") {
      // nouveau processus : l'envoi est oublié ; la version dit si l'installation a pris
      try { S.info = await api.get("/api/info"); } catch (_) { UPD.last = last; return; }
      const ok = !!UPD.expect && S.info && S.info.version === UPD.expect;
      updateShow(ok ? "Installé : Bae Cuisine " + UPD.expect + " tourne sur le robot (redémarré)." : "Le robot a redémarré sans la nouvelle version (" + (S.info && S.info.version) + ") : regarde son journal.", !ok);
      UPD.expect = null; return updateStop();
    }
    if (last === "waiting" && d.state === "idle") { UPD.expect = null; updateStop(); return updateShow("Envoi oublié (le robot a redémarré sans l'installer) : renvoie le fichier.", true); }
    const [t, warn] = updateText(d);
    if (t) updateShow(t, warn); else if (UPD_BUSY.includes(last)) updateShow("", false);   // sinon : dernier message gardé
    if (!UPD_BUSY.includes(d.state)) { UPD.expect = null; updateStop(); }
  }
  function updateFollow() { if (!UPD.timer) UPD.timer = setInterval(updatePoll, 2000); updatePoll(); }
  function updateReady() { if (UPD.send) UPD.send.disabled = !!UPD.xhr || !(UPD.file && UPD.file.files && UPD.file.files.length); }
  // Raison d'un refus arrivé comme une connexion coupée (le robot répond puis ferme sans lire tout le corps) :
  // l'état du robot, relu après coup, la donne s'il a changé pendant l'envoi.
  async function updateExplain(before) {
    let d = null;
    try { d = await api.get("/api/update"); } catch (e) {
      if (e.auth) return updateShow("Refusé : appairage perdu, appaire de nouveau cet appareil.", true);
      return updateShow("Envoi interrompu : robot injoignable, vérifie le Wi-Fi puis réessaie.", true);
    }
    UPD.last = d.state;
    if (UPD_BUSY.includes(d.state) && d.state !== "receiving") { updateShow(updateText(d)[0], false); return updateFollow(); }
    if (d.state === "receiving") return updateShow("Refusé : une mise à jour est déjà en cours d'envoi. Réessaie dans un instant.", true);
    if ((d.state === "refused" || d.state === "expired") && JSON.stringify(d) !== before) return updateShow("Refusé : " + (d.reason || "envoi refusé"), true);
    updateShow("Refusé : envoi interrompu (Wi-Fi coupé, ou fichier refusé par le robot avant la fin de l'envoi). Réessaie.", true);
  }
  async function updateSend(f) {
    if (!/\.apk$/i.test(f.name)) return updateShow("Refusé : choisis un fichier .apk.", true);
    if (!f.size) return updateShow("Refusé : fichier vide.", true);
    if (f.size > UPD_MAX) return updateShow("Refusé : fichier trop gros (64 Mo au maximum).", true);
    // état du robot d'abord : un refus d'avant le corps (409…) arriverait sinon comme une connexion coupée
    UPD.xhr = true; updateReady(); updateShow("Vérification de l'état du robot…", false);
    let before = null;
    try { before = await api.get("/api/update"); } catch (e) {
      UPD.xhr = null; updateReady();
      return updateShow(e.auth ? "Refusé : appairage perdu, appaire de nouveau cet appareil." : "Robot injoignable : vérifie le Wi-Fi.", true);
    }
    if (UPD_BUSY.includes(before.state)) {
      UPD.xhr = null; updateReady(); UPD.last = before.state;
      updateShow(before.state === "receiving" ? "Refusé : une mise à jour est déjà en cours d'envoi." : updateText(before)[0], before.state === "receiving");
      return updateFollow();
    }
    const snap = JSON.stringify(before);
    const x = new XMLHttpRequest();
    UPD.xhr = x; UPD.pct = 0;
    x.open("POST", api.base + "/api/update");
    x.setRequestHeader("Content-Type", UPD_TYPE);
    x.setRequestHeader("Authorization", "Bearer " + api.token);
    const bar = (v) => { if (UPD.bar) { UPD.bar.hidden = v === null; if (v !== null) UPD.bar.value = v; } };
    x.upload.onprogress = (e) => { if (e.lengthComputable) { UPD.pct = Math.round(e.loaded * 100 / e.total); bar(UPD.pct); updateShow("Envoi… " + UPD.pct + " %", false); } };
    x.upload.onload = () => updateShow("Vérification par le robot…", false);
    const done = () => { UPD.xhr = null; bar(null); updateReady(); };
    x.onload = () => {
      done();
      let d = null; try { d = JSON.parse(x.responseText); } catch (_) {}
      if (x.status === 401) { api.token = null; store.set("token", null); return updateShow("Refusé : appairage perdu, appaire de nouveau cet appareil.", true); }
      if (x.status === 202 && d) { UPD.expect = d.version; UPD.last = d.state; updateShow(updateText(d)[0], false); return updateFollow(); }
      updateShow("Refusé : " + ((d && (d.error || d.reason)) || "erreur " + x.status), true);
    };
    x.onerror = () => { done(); updateExplain(snap); };
    bar(0); updateShow("Envoi… 0 %", false);
    x.send(f);
  }
  // ------------------------------------------------------------------ APPAREILS APPAIRÉS
  // liste (dernière utilisation), retrait d'un appareil, « me déconnecter » ; un jeton inutilisé expire tout seul
  function devicesSection() {
    if (!api.token) return null;
    const box = h("div", { class: "rows" }, h("p", { class: "muted small" }, T("Chargement…")));
    const day = (ms) => new Date(ms).toLocaleDateString(LOC(), { day: "numeric", month: "short", year: "numeric" });
    const forget = (d) => openSheet(h("h2", null, d.self ? T("Me déconnecter") : T("Retirer")),
      h("p", { class: "muted" }, d.self ? T("Déconnecter ce téléphone ? Il faudra l'appairer de nouveau avec le code du robot.") : T("Retirer cet appareil ? Il devra être appairé de nouveau avec le code du robot.")),
      h("button", { class: "btn danger", onclick: async () => {
        closeSheet();
        try {
          if (d.self) { await api.post("/api/pair/forget"); api.token = null; store.set("token", null); toast(T("Ce téléphone n'est plus appairé")); render(); }
          else { await api.post("/api/devices/revoke", { id: d.id }); toast(T("Appareil retiré")); load(); }
        } catch (e) { if (e.auth) render(); else toast(e.message); }
      } }, d.self ? T("Me déconnecter") : T("Retirer")),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler")));
    async function load() {
      let r = null;
      try { r = await api.get("/api/devices"); } catch (e) { if (e.auth) return render(); fillEl(box, h("p", { class: "muted small" }, e.message)); return; }
      fillEl(box, (r.devices || []).map((d) => h("div", { class: "row" },
        h("span", { class: "tx" }, h("b", null, d.self ? T("{0} (ce téléphone)", d.name) : d.name),
          h("span", null, T("appairé le {0} · utilisé le {1}", day(d.createdAt), day(d.lastUsedAt)))),
        h("button", { class: "btn ghost small", onclick: () => forget(d) }, d.self ? T("Me déconnecter") : T("Retirer")))),
        h("p", { class: "muted small" }, T("Un appareil inutilisé pendant {0} jours est retiré tout seul.", r.expireDays || 180)));
    }
    setTimeout(load, 0);
    return h("section", { class: "set" }, h("h2", null, T("Appareils appairés")), box);
  }

  // Lecture seule : rien n'est importé. Le canal des alertes n'est pas exporté (le robot le retire).
  function exportSection() {
    if (!api.token) return null;
    async function exportData(e) {
      const b = e.currentTarget; b.disabled = true;
      try {
        const res = await fetch("/api/export", { headers: { Authorization: "Bearer " + api.token }, cache: "no-store" });
        if (res.status === 401) { api.token = null; store.set("token", null); render(); return; }
        if (!res.ok) throw new Error(T("Export impossible ({0})", res.status));
        const name = (/filename="([^"]+)"/.exec(res.headers.get("Content-Disposition") || "") || [])[1] || "bae-cuisine-donnees.json";
        const url = URL.createObjectURL(await res.blob());
        const a = h("a", { href: url, download: name });
        document.body.appendChild(a); a.click(); a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
        toast(T("Données exportées : {0}", name));
      } catch (err) { toast(err.message); }
      finally { b.disabled = false; }
    }
    return h("section", { class: "set" }, h("h2", null, T("Mes données")),
      h("p", { class: "muted small" }, T("Tes recettes créées, favoris, notes, semaine, rappels, historique et réglages, dans un fichier à garder. Rien n'est modifié sur le robot.")),
      h("button", { class: "btn ghost", onclick: exportData }, T("Exporter mes données (.json)")));
  }
  function updateSection() {
    const title = h("h2", null, "Mise à jour");
    if (!api.token) return h("section", { class: "set" }, title,
      h("p", { class: "muted small" }, "Installe sur le robot l'APK compilé sur ce PC. Réservé aux appareils appairés."),
      h("button", { class: "btn ghost", onclick: () => pairSheet(() => render()) }, "Appairer cet appareil"));
    // la page peut être redessinée pendant un envoi : barre, bouton et message sont repris de UPD
    const msg = UPD.el = h("p", { class: "note", role: "status", "aria-live": "polite", hidden: true });
    const sending = UPD.xhr instanceof XMLHttpRequest;
    const bar = UPD.bar = h("progress", { class: "upd-bar", max: "100", value: String(sending ? UPD.pct : 0), hidden: !sending, "aria-label": "Progression de l'envoi" });
    const file = UPD.file = h("input", { type: "file", id: "upd-file", accept: ".apk," + UPD_TYPE, "aria-label": "Fichier .apk de Bae Cuisine" });
    const send = UPD.send = h("button", { class: "btn primary", disabled: true }, "Envoyer au robot");
    file.addEventListener("change", updateReady);
    send.addEventListener("click", () => { const f = file.files && file.files[0]; if (f && !UPD.xhr) updateSend(f); });
    updateShow(UPD.msg[0], UPD.msg[1]);
    updateReady();
    if (!UPD.xhr) setTimeout(updateFollow, 0);   // un envoi en attente ou en cours d'installation reste suivi
    return h("section", { class: "set" }, title,
      h("p", { class: "muted small" }, "Installe sur le robot l'APK compilé sur ce PC (app\\build\\outputs\\apk\\release\\app-release.apk). Le robot vérifie qu'il s'agit de Bae Cuisine, " +
        "signé par la même clé et plus récent, puis demande une confirmation sur son écran. 64 Mo au maximum."),
      h("label", { class: "field", for: "upd-file" }, h("span", null, "Fichier .apk"), file),
      bar, h("div", { class: "btn-row" }, send), msg);
  }

  // ------------------------------------------------------------------ CRÉER / IMPORTER UNE RECETTE
  // Lecture d'une recette collée (site web, message) : lignes d'ingrédients (« 200 g de farine ») et étapes ;
  // les réglages robot écrits dans le texte (« 5 min / 100 °C / vitesse 1 », « Turbo », « pétrir 2 min ») sont reconnus.
  const UNIT_RE = /^(\d+(?:[.,]\d+)?|\d+\/\d+)\s*(kg|g|gr|ml|cl|dl|l|c\. ?à ?s\.?|c\. ?à ?c\.?|c\.s\.|c\.c\.|cuill[eè]res? à (?:soupe|café)|pinc[ée]es?|gousses?|sachets?|bo[iî]tes?|tranches?|brins?|bottes?|verres?)?\.?\s+(?:de\s+|d['’])?(.+)$/i;
  function parseIngredient(line) {
    const m = UNIT_RE.exec(line.trim().replace(/^[-•*·]\s*/, ""));
    return m ? { qty: m[1].replace(",", "."), unit: m[2] || "", name: m[3].trim() } : { qty: "", unit: "", name: line.trim().replace(/^[-•*·]\s*/, "") };
  }
  function parseSetting(text) {
    const t = Guide.norm(text);
    const mn = /(\d+(?:[.,]\d+)?)\s*(min|minutes|mn)\b/.exec(t), sc = /(\d+)\s*(s|sec|secondes?)\b/.exec(t);
    // « 5 min 30 sec » : les deux s'additionnent
    const seconds = (mn ? Math.round(parseFloat(mn[1].replace(",", ".")) * 60) : 0) + (sc ? Number(sc[1]) : 0);
    const temp = /(\d{2,3})\s*°/.exec(t), sp = /vitesse\s*(\d+)/.exec(t);
    if (/turbo/.test(t)) return { program: "turbo", pulses: Math.max(1, Math.min(10, seconds || 2)) };
    if (/petri|malax/.test(t) && seconds) return { program: "petrir", seconds: Math.min(120, seconds) };
    if (/vapeur|varoma/.test(t) && seconds) return { program: "vapeur", seconds: Math.min(99 * 60, seconds) };
    if (!seconds || (!sp && !temp)) return null;
    let tempC = temp ? Math.round(Number(temp[1]) / 5) * 5 : 0; if (tempC > 130) return null;   // four : pas un réglage robot
    if (tempC && tempC < 45) tempC = Number(temp[1]) <= 41 ? 37 : 45;   // le robot propose 37, puis 45 à 130 °C
    // ramené dans les limites du robot (Safety.kt) : la recette collée reste enregistrable, les puces montrent la valeur retenue
    const reverse = /sens inverse|inverse/.test(t); let speed = Math.max(1, Math.min(10, sp ? Number(sp[1]) : 1)); if (tempC || reverse) speed = Math.min(3, speed);
    return { program: "manuel", seconds: Math.min((speed > 6 ? 15 : 99) * 60, seconds), speed, tempC, reverse };
  }
  function parsePasted(text) {
    const lines = text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    const out = { title: "", ingredients: [], steps: [] };
    let mode = "";
    for (const l of lines) {
      const n = Guide.norm(l);
      if (/^ingredients?\b/.test(n)) { mode = "ing"; continue; }
      if (/^(preparation|etapes?|instructions?|recette)\b/.test(n)) { mode = "step"; continue; }
      if (!out.title && !UNIT_RE.test(l) && l.length < 90 && !mode) { out.title = l; continue; }
      if ((mode === "ing" || (!mode && UNIT_RE.test(l))) && l.length < 90 && !/[.!]$/.test(l)) { out.ingredients.push(parseIngredient(l)); continue; }
      mode = "step";
      for (const sent of l.replace(/^\d+[.)]\s*/, "").replace(/([.!])\s+(?=[A-ZÉÈÀ])/g, "$1\n").split("\n")) if (sent.trim()) out.steps.push({ text: sent.trim(), machine: parseSetting(sent) });
    }
    return out;
  }
  function pageCreate() {
    const D = S.draft || (S.draft = { title: "", servings: 4, totalMinutes: 30, ingredients: [], steps: [] });
    const err = h("p", { class: "err", role: "alert", hidden: true });
    const paste = h("textarea", { id: "paste", "aria-label": T("Recette collée"), rows: 4, placeholder: T("Colle ici une recette trouvée sur internet (titre, ingrédients, étapes)…") });
    const ckUrl = h("input", { id: "ck-url", type: "url", inputmode: "url", "aria-label": T("Lien Cookomix"), placeholder: "https://www.cookomix.com/recettes/…" });
    const title = h("input", { id: "c-title", value: D.title, placeholder: T("Nom de la recette"), oninput: (e) => (D.title = e.target.value) });
    const serv = h("input", { id: "c-serv", type: "number", min: 1, max: 20, value: D.servings, oninput: (e) => (D.servings = Number(e.target.value)) });
    const mins = h("input", { id: "c-min", type: "number", min: 0, max: 600, value: D.totalMinutes, oninput: (e) => (D.totalMinutes = Number(e.target.value)) });
    const ingTa = h("textarea", { id: "c-ing", rows: 5, placeholder: T("Un ingrédient par ligne : 200 g farine, 2 œufs, 50 cl lait…"), oninput: (e) => (D.ingredients = e.target.value.split(/\n/).filter((x) => x.trim()).map(parseIngredient)) },
      D.ingredients.map((i) => [i.qty, i.unit, i.name].filter(Boolean).join(" ")).join("\n"));
    const stepsBox = h("div", { class: "csteps" });
    const drawSteps = () => fillEl(stepsBox, ...D.steps.map((s, i) => h("div", { class: "cstep" },
      h("span", { class: "no num" }, i + 1),
      h("div", { class: "cb" }, h("textarea", { rows: 2, id: "c-step-" + i, "aria-label": T("Étape {0}", i + 1), oninput: (e) => (s.text = e.target.value) }, s.text),
        s.machine ? h("div", { class: "setting" }, settingChips(Object.assign({ speed: 0, tempC: 0, seconds: 0 }, s.machine)), s.machine.program === "manuel" ? machineEditor(s.machine, drawSteps) : null, h("button", { class: "link", onclick: () => { s.machine = null; s.needsReview = false; s.reviewed = true; drawSteps(); } }, T("Retirer le réglage")))
          : h("button", { class: "link", onclick: () => { s.machine = { program: "manuel", seconds: 60, speed: 3, tempC: 100, reverse: false }; s.needsReview = false; s.reviewed = true; drawSteps(); } }, T("+ Réglage robot (1 min · 100 °C · vitesse 3)")),
        // réglage lu automatiquement (import) : reste « à vérifier » jusqu'à une validation explicite (ReviewMarks côté robot)
        s.machine && s.needsReview ? h("p", { class: "note warn" }, T("Réglage importé : compare-le au texte de l'étape. "),
          h("button", { class: "link", onclick: () => { s.needsReview = false; s.reviewed = true; drawSteps(); } }, T("J'ai vérifié ce réglage"))) : null),
      h("button", { class: "icon-btn", "aria-label": T("Supprimer l'étape {0}", i + 1), onclick: () => { D.steps.splice(i, 1); drawSteps(); } }, svg(ICON.x)))));
    drawSteps();
    return [
      h("header", { class: "top sub" }, backBtn("#recettes"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Mes recettes")), h("h1", null, D.id ? T("Modifier") : T("Créer une recette"))), robotChip()),
      h("section", { class: "set" }, h("h2", null, T("Importer depuis Cookomix")),
        h("p", { class: "muted small" }, T("Colle le lien d'une recette cookomix.com : le robot la lit, et les réglages (« 15 sec/vitesse 10 », « 100 °C ») deviennent des réglages du robot, vérifiés par ses limites de sécurité.")),
        ckUrl,
        h("button", { class: "btn ghost", onclick: async (e) => {
          const b = e.currentTarget; if (b.disabled) return; b.disabled = true;
          try {
            const res = await api.post("/api/import/cookomix", { url: ckUrl.value });
            const r = res.recipe;
            Object.assign(D, { title: r.title, servings: r.servings || D.servings, totalMinutes: r.totalMinutes || D.totalMinutes,
              ingredients: r.ingredients.map(parseIngredient), steps: r.steps.map((t) => { const m = parseSetting(t); return { text: t, machine: m, needsReview: !!m }; }), imported: true, source: r.source });
            render();
            toast(T("{0} réglage(s) robot reconnu(s). Vérifie les étapes avant d'enregistrer.", D.steps.filter((s) => s.machine).length));
          } catch (err) { if (err.auth) pairSheet(); else toast(err.message || T("Import impossible.")); }
          finally { b.disabled = false; }
        } }, svg(ICON.plus), T("Importer la recette"))),
      h("section", { class: "set" }, h("h2", null, T("Importer depuis le web")), paste,
        h("button", { class: "btn ghost", onclick: () => { const p = parsePasted(paste.value); if (!p.steps.length && !p.ingredients.length) return toast(T("Rien de reconnu : vérifie le texte collé."));
          Object.assign(D, { title: p.title || D.title, ingredients: p.ingredients.length ? p.ingredients : D.ingredients, steps: p.steps.length ? p.steps.map((s) => Object.assign(s, { needsReview: !!s.machine })) : D.steps, imported: true }); render();
          toast(T("{0} réglage(s) robot reconnu(s). Vérifie et complète les étapes.", p.steps.filter((s) => s.machine).length)); } }, T("Lire la recette collée"))),
      h("section", { class: "set" }, h("h2", null, T("La recette")),
        h("label", { class: "field", for: "c-title" }, h("span", null, T("Titre")), title),
        h("div", { class: "fields" }, h("label", { class: "field", for: "c-serv" }, h("span", null, T("Personnes")), serv), h("label", { class: "field", for: "c-min" }, h("span", null, T("Temps total (min)")), mins)),
        h("label", { class: "field", for: "c-ing" }, h("span", null, T("Ingrédients")), ingTa)),
      h("section", { class: "set" }, h("h2", null, T("Étapes")), stepsBox,
        h("button", { class: "btn ghost", onclick: () => { D.steps.push({ text: "", machine: null }); drawSteps(); } }, svg(ICON.plus), T("Ajouter une étape")),
        h("p", { class: "muted small" }, T("Les réglages robot sont vérifiés avec les limites de sécurité (vitesse 3 maximum en chauffant, etc.). Au moins une étape doit utiliser le robot."))),
      err,
      h("button", { class: "btn primary big", onclick: async () => {
        D.title = title.value; err.hidden = true;
        try {
          const res = await api.post("/api/recipes", { recipe: { id: D.id, title: D.title, servings: D.servings, totalMinutes: D.totalMinutes, ingredients: D.ingredients, steps: D.steps, tags: D.imported ? (D.source ? ["importée", "cookomix"] : ["importée"]) : [] } });
          S.draft = null; toast(T("Recette enregistrée")); await loadRecipes(); S.full = {}; openRecipe(res.id);
        } catch (e) { if (e.auth) pairSheet(); else { err.textContent = e.message; err.hidden = false; } }
      } }, svg(ICON.check), T("Enregistrer la recette")),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ ASSISTANT « UN PROBLÈME ? »
  // Conseils concrets ; quand le robot peut aider, un réglage proposé s'ouvre dans la fenêtre du mode manuel
  // (vérifié par les limites de sécurité, et rien ne démarre sans « Démarrer »).
  const FIXES = [
    { t: "C'est trop liquide", why: "Trop d'eau, ou pas assez de réduction.", tips: ["Retire le bouchon du couvercle et pose le panier dessus : la vapeur s'échappe, la sauce réduit sans éclabousser.", "Pour une soupe : une petite pomme de terre en morceaux, cuite puis mixée, épaissit naturellement."], act: ["Réduire 5 min à 100 °C, lame à l'envers", { program: "manuel", seconds: 300, speed: 1, tempC: 100, reverse: true }] },
    { t: "C'est trop épais", why: "Ça a trop réduit, ou les féculents ont bu le liquide.", tips: ["Ajoute 50 à 100 ml d'eau ou de bouillon chaud, puis mélange.", "Pour une sauce à la crème : un peu de lait plutôt que de l'eau."], act: ["Mélanger 20 s (après avoir ajouté le liquide)", { program: "manuel", seconds: 20, speed: 3, tempC: 0, reverse: true }] },
    { t: "Ça accroche ou ça sent le brûlé", why: "Trop chaud, trop longtemps, ou pas assez de liquide au fond.", tips: ["Arrête la chauffe tout de suite. Ne gratte pas le fond : transvase ce qui n'a pas brûlé dans un autre récipient.", "Pour la suite : un peu plus de liquide au départ, et une température plus basse (95 °C au lieu de 100 °C)."], act: null },
    { t: "Ce n'est pas assez cuit", why: "Morceaux trop gros, ou légumes et légumineuses plus durs que prévu.", tips: ["Coupe plus petit la prochaine fois.", "Haricots secs : toujours bien trempés la veille."], act: ["Cuire 10 min de plus à 100 °C, lame à l'envers", { program: "manuel", seconds: 600, speed: 1, tempC: 100, reverse: true }] },
    { t: "Il reste des grumeaux", why: "La farine ou la poudre est tombée d'un coup, ou le mélange n'était pas assez chaud.", tips: ["Pour une béchamel ou une crème : mixe quelques secondes, puis remets à chauffer doucement."], act: ["Mixer 15 s vitesse 6 (à froid ou tiède)", { program: "manuel", seconds: 15, speed: 6, tempC: 0 }] },
    { t: "Pas assez mixé", why: "Temps trop court, ou bol trop plein.", tips: ["Plus le bol est plein, plus il faut de temps. Monte la vitesse progressivement."], act: ["Mixer 30 s vitesse 8", { program: "manuel", seconds: 30, speed: 8, tempC: 0 }] },
    { t: "C'est trop salé", why: "Bouillon cube + sel, ou trop réduit.", tips: ["Ajoute du liquide non salé (eau, crème, lait de coco) ou un féculent (pomme de terre, riz) qui absorbe le sel.", "Un filet de citron ou un peu de sucre équilibre aussi."], act: null },
    { t: "C'est fade", why: "Pas assez de sel, d'acidité ou d'épices.", tips: ["Sale par petites pincées et goûte.", "Un trait de citron ou de vinaigre réveille un plat, et des herbes fraîches à la fin."], act: null },
    { t: "Ça déborde ou ça éclabousse", why: "Bol trop plein, ou vitesse trop haute pour un liquide chaud.", tips: ["Ne dépasse pas le trait maximum du bol.", "Pour mixer chaud : bouchon en place, et vitesse augmentée doucement."], act: null },
    { t: "C'est trop épicé ou trop pimenté", why: "Piment, harissa ou poivre trop dosés ; le piquant se concentre en réduisant.", tips: ["Ajoute du gras ou du doux : crème, yaourt, lait de coco ou 1 c. à café de sucre, puis mélange 20 s vitesse 2 sens inverse.", "Allonge avec du bouillon ou une boîte de tomates concassées si c'est une sauce.", "À table : sers avec du riz, du pain ou un yaourt nature à côté."], act: ["Mélanger 20 s (après l'ajout)", { program: "manuel", seconds: 20, speed: 2, tempC: 0, reverse: true }] },
    { t: "C'est trop sucré", why: "Fruits très mûrs, ou sucre en double (sucre + miel).", tips: ["Ajoute de l'acidité : un trait de jus de citron ou de vinaigre doux.", "Pour une crème ou un dessert : une pincée de sel fait ressortir le reste.", "Dilue avec la même base non sucrée (lait, crème, fruits nature)."] },
    { t: "La sauce a tranché (le gras se sépare)", why: "Trop chaud, ou le gras ajouté d'un coup.", tips: ["Arrête la chauffe et laisse tiédir 2 minutes.", "Ajoute 1 c. à soupe d'eau froide (ou un glaçon) puis mixe 10 s vitesse 4.", "Mayonnaise ratée : un jaune d'œuf neuf dans un bol propre, puis verse la mayonnaise ratée dessus petit à petit en mélangeant."], act: ["Remixer 10 s (vitesse 4)", { program: "manuel", seconds: 10, speed: 4 }] },
    { t: "La pâte colle trop", why: "Trop d'eau ou d'œuf, ou farine faible.", tips: ["Ajoute la farine cuillère par cuillère, pétrin 20 s entre chaque ajout.", "Laisse reposer 15 minutes au frais avant de juger : la farine boit encore.", "Farine le plan de travail plutôt que la pâte."], act: ["Pétrir 30 s", { program: "petrir", seconds: 30 }] },
    { t: "La pâte est trop sèche ou s'émiette", why: "Pas assez de liquide, ou farine qui boit beaucoup.", tips: ["Ajoute de l'eau 1 c. à soupe à la fois, pétrin 20 s entre chaque.", "Pour une pâte sablée : un peu de beurre mou ou un jaune d'œuf."], act: ["Pétrir 20 s", { program: "petrir", seconds: 20 }] },
    { t: "Le chocolat a figé ou graine", why: "Une goutte d'eau ou une chauffe trop forte.", tips: ["Ajoute 1 c. à café d'huile neutre ou de beurre et mélange à 37 °C.", "S'il a brûlé (odeur, grains secs) : il faut recommencer, il ne se rattrape pas."], act: ["Mélanger 2 min à 37 °C", { program: "manuel", seconds: 120, speed: 2, tempC: 37 }] },
  ];
  // le robot accepte un nouveau réglage seulement sans cuisson en cours (une pause compte comme en cours)
  const robotFree = () => { const run = S.robot && S.robot.run; return !run || ["done", "stopped"].includes(run.phase); };
  function helpSheet() {
    const run = S.robot && S.robot.run, fr = run && run.recipeId !== "manuel" ? S.full[run.recipeId] : null;
    openSheet(h("h2", null, T("Un problème ?")),
      fr ? h("button", { class: "btn ghost left-btn", onclick: () => rescueSheet(fr, run.step) }, svg(ICON.rev), T("J'ai oublié un ingrédient ou raté une étape")) : null,
      h("p", { class: "muted" }, T("Choisis ce qui se passe :")),
      h("div", { class: "fixes" }, FIXES.map((f) => h("details", { class: "fix" }, h("summary", null, T(f.t)),
        h("p", { class: "muted small" }, T("Pourquoi : {0}", T(f.why))),
        h("ul", null, f.tips.map((t) => h("li", null, T(t)))),
        f.act ? h("button", { class: "btn ghost", onclick: () => { closeSheet(); if (!robotFree()) return toast(T("Le robot est occupé : attends la fin de la cuisson, ou arrête-la (Stop), avant de lancer ce réglage.")); manualSheet(f.act[0], f.act[1]); } }, svg(ICON.play), T(f.act[0])) : null))),
      h("div", { class: "sheet-actions" }, h("button", { class: "btn ghost", onclick: closeSheet }, T("Fermer"))));
  }

  // ------------------------------------------------------------------ RATTRAPAGE (oubli d'un ingrédient, étape ratée)
  // conseil selon la nature de l'ingrédient oublié et le moment de la recette
  function rescueAdvice(name, cooked) {
    const n = norm(name);
    if (/sel|poivre|epice|cumin|curry|paprika|cannelle|muscade|herbe|persil|coriandre|basilic|ciboulette|thym|laurier|origan|piment|sauce soja|bouillon cube/.test(n))
      return { t: T("Ajoute-le maintenant"), d: T("Les épices, herbes et assaisonnements s'ajoutent à tout moment : verse par l'ouverture du couvercle, puis mélange 10 s vitesse 2 sens inverse. Herbes fraîches : plutôt à la fin."), act: ["Mélanger 10 s", { program: "manuel", seconds: 10, speed: 2, tempC: 0, reverse: true }] };
    if (/huile|vinaigre|sauce|jus de citron|moutarde|concentre de tomate|lait de coco|\bvin\b/.test(n))
      return { t: T("Ajoute-le maintenant"), d: T("Verse par l'ouverture du couvercle et mélange 10 s vitesse 2 sens inverse ; prolonge la cuisson de 2 min si c'est un liquide froid."), act: ["Mélanger 10 s", { program: "manuel", seconds: 10, speed: 2, tempC: 0, reverse: true }] };
    if (/oignon|ail|echalote/.test(n) && cooked)
      return { t: T("Fais-le revenir à part"), d: T("Émincé, 5 min à la poêle avec un filet d'huile, puis ajoute-le dans le bol : il n'aura pas de goût cru.") };
    if (/carotte|pomme de terre|patate|navet|celeri|courge|potiron|lentille|pois chiche|haricot sec|riz|pates?\b/.test(n))
      return { t: T("Ajoute-le et prolonge la cuisson"), d: T("Coupé petit, puis 8 à 12 min de plus à 100 °C, vitesse 1 sens inverse. Goûte avant de servir."), act: ["Cuire 10 min de plus à 100 °C", { program: "manuel", seconds: 600, speed: 1, tempC: 100, reverse: true }] };
    if (/viande|poulet|boeuf|porc|agneau|dinde|saucisse|lardon|poisson|saumon|crevette|cabillaud/.test(n))
      return { t: T("Cuis-le à part"), d: T("À la poêle jusqu'à cuisson complète (plus de rose au cœur pour la volaille et le porc), puis ajoute-le à la fin. Ne raccourcis jamais la cuisson d'une viande.") };
    if (/oeuf/.test(n))
      return { t: cooked ? T("Ajoute-le hors du feu") : T("Ajoute-le maintenant"), d: cooked ? T("Laisse tiédir 2 min, puis incorpore l'œuf battu à vitesse 2, sans chauffer au-delà de 80 °C (sinon il cuit en grains).") : T("Mélange 15 s vitesse 3.") };
    if (/farine|maizena|fecule|levure|bicarbonate/.test(n))
      return { t: cooked ? T("Délaye-la d'abord") : T("Ajoute-la maintenant"), d: cooked ? T("Délaye-la dans un peu de liquide froid avant de l'ajouter, sinon elle fait des grumeaux. Levure oubliée dans un gâteau déjà cuit : ça ne se rattrape pas, sers-le en biscuit.") : T("Mélange 15 s vitesse 4.") };
    if (/creme|lait|beurre|fromage|parmesan|yaourt/.test(n))
      return { t: T("Ajoute-le à la fin"), d: T("Les produits laitiers s'ajoutent bien en fin de cuisson : 1 min à 90 °C, vitesse 2 sens inverse, pour ne pas faire trancher."), act: ["Mélanger 1 min à 90 °C", { program: "manuel", seconds: 60, speed: 2, tempC: 90, reverse: true }] };
    if (/sucre|miel|sirop|chocolat/.test(n))
      return { t: T("Ajoute-le maintenant"), d: T("Mélange 20 s vitesse 3 ; dans une préparation chaude, il fond tout seul.") };
    return { t: T("Ajoute-le maintenant si c'est possible"), d: T("Coupé petit, mélange 10 à 20 s vitesse 2 sens inverse, et prolonge un peu la cuisson s'il doit cuire.") };
  }
  function rescueSheet(fr, step) {
    const passed = fr.steps.slice(0, Math.max(0, step) + 1).flatMap((s) => Guide.stepIngredients(fr, s));
    const all = fr.ingredients.flatMap((g) => g.items);
    const list = (passed.length ? passed : all).filter((x, i, a) => a.findIndex((y) => y.name === x.name) === i).slice(0, 20);
    const cooked = fr.steps.slice(0, step).some((s) => s.machine && (s.machine.tempC || s.machine.program === "rissoler"));
    const out = h("div", { class: "fixes" }, list.map((it) => {
      const a = rescueAdvice(it.name, cooked);
      return h("details", { class: "fix" }, h("summary", null, it.name),
        h("p", null, h("b", null, a.t)), h("p", { class: "muted small" }, a.d),
        a.act ? h("button", { class: "btn ghost", onclick: () => { closeSheet(); if (!robotFree()) return toast(T("Le robot est occupé : attends la fin de la cuisson, ou arrête-la (Stop), avant de lancer ce réglage.")); manualSheet(a.act[0], a.act[1]); } }, svg(ICON.play), T(a.act[0])) : null);
    }));
    openSheet(h("h2", null, T("Qu'as-tu oublié ?")), h("p", { class: "muted small" }, passed.length ? T("Les ingrédients des étapes faites et en cours :") : T("Tous les ingrédients de la recette :")), out,
      h("details", { class: "fix" }, h("summary", null, T("J'ai raté une étape (réglage, temps)")),
        h("p", { class: "muted small" }, T("Pas de panique : laisse le robot finir l'étape en cours, puis lance l'étape manquée toute seule depuis « En images » de la recette (bouton « Lancer au robot » sous l'étape). Trop cuit ou brûlé : transvase sans gratter le fond.")),
        h("button", { class: "btn ghost", onclick: () => { closeSheet(); openRecipe(fr.id); S.rtab = "steps"; } }, T("Voir les étapes"))),
      h("div", { class: "sheet-actions" }, h("button", { class: "btn ghost", onclick: closeSheet }, T("Fermer"))));
  }

  // ------------------------------------------------------------------ IL ME MANQUE UN INGRÉDIENT
  function missingSheet(r) {
    const items = r.ingredients.flatMap((g) => g.items).filter((x, i, a) => a.findIndex((y) => y.name === x.name) === i && !/^eau( |$)/.test(norm(x.orig || x.name)));
    const rows = items.map((it) => {
      // un « remplaçant » déjà nommé dans l'ingrédient (« potiron ou butternut » → butternut) n'en est pas un
      const alts0 = (Guide.subsFor(it.orig || it.name) || []).filter((t) => !norm(it.orig || it.name).includes(norm(t).split(" (")[0]));
      const alts = alts0.length ? alts0 : null;
      return h("details", { class: "fix" + (alts ? "" : " none") }, h("summary", null, it.name),
        alts ? h("ul", null, alts.map((t) => h("li", null, t))) : h("p", { class: "muted small" }, T("Pas de remplaçant sûr : garde-le, ou cherche une autre recette avec ce que tu as (Mon frigo).")));
    });
    openSheet(h("h2", null, T("Il me manque…")), h("p", { class: "muted small" }, T("Touche l'ingrédient qui manque. Le robot ne change rien tout seul : verse le remplaçant au même moment, même quantité sauf indication. En gris : pas de remplaçant sûr.")),
      h("div", { class: "fixes" }, rows), h("div", { class: "sheet-actions" }, h("button", { class: "btn ghost", onclick: closeSheet }, T("Fermer"))));
  }

  // ------------------------------------------------------------------ PRÊT POUR XX:XX
  // à partir de l'heure du repas : quand commencer, quand lancer le robot, rappels sur le téléphone (gardés par le robot)
  const hm = (d) => d.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" });
  function readyPlan(r, serve) {
    const steps = r.steps || [];
    const robotMin = Math.max(1, Math.round(steps.reduce((a, s) => a + (s.machine ? s.machine.seconds || 0 : 0), 0) / 60
      + steps.filter((s) => s.stop === "add" || s.stop === "hand").length * 1.5 + steps.reduce((a, s) => a + (s.timerMinutes || 0), 0)));
    const total0 = Math.max(r.totalMinutes || r.minutes || 0, robotMin);
    const prep = r.prepMinutes > 0 ? r.prepMinutes : Math.min(20, Math.max(5, Math.round((total0 - robotMin) * 0.4)));
    const total = Math.max(total0, robotMin + prep);
    const after = Math.max(0, total - robotMin - prep);
    const start = new Date(serve - (total + 5) * 60e3), launch = new Date(start.getTime() + prep * 60e3), end = new Date(launch.getTime() + robotMin * 60e3);
    return { robotMin, total, prep, after, start, launch, end, serve: new Date(serve) };
  }
  const readyState = () => { try { return JSON.parse(store.get("ready") || "null"); } catch (_) { return null; } };
  function readySheet(r) {
    const now = new Date();
    const total = Math.max(r.totalMinutes || r.minutes || 30, 5);
    const earliest = new Date(now.getTime() + (total + 10) * 60e3);
    let def = new Date(now); def.setHours(19, 30, 0, 0);
    if (def < earliest) { def = new Date(Math.ceil(earliest.getTime() / 300e3) * 300e3); }
    const input = h("input", { type: "time", value: hm(def), step: 300, "aria-label": T("Heure du repas"), class: "time-in" });
    const box = h("div", { class: "ready-plan" });
    const draw = () => {
      if (!/^\d{1,2}:\d{2}/.test(input.value)) { fillEl(box, h("p", { class: "note warn" }, T("Choisis une heure."))); box.P = null; return; }
      const [H, M] = input.value.split(":").map(Number);
      const serve = new Date(now); serve.setHours(H || 0, M || 0, 0, 0);
      if (serve < now) serve.setDate(serve.getDate() + 1);
      const P = readyPlan(r, serve.getTime());
      const late = P.start < now;
      const row = (t, b, d) => h("div", { class: "rp-row" }, h("b", { class: "num" }, hm(t)), h("span", null, h("b", null, b), d ? h("span", { class: "muted small" }, d) : null));
      const stopsTxt = r.stops === 1 ? T("1 arrêt") : T("{0} arrêts", r.stops);
      fillEl(box,
        late ? h("p", { class: "note warn" }, T("Trop juste : en commençant maintenant, c'est prêt vers {0}.", hm(new Date(now.getTime() + (P.total + 5) * 60e3)))) : null,
        P.serve.getDate() !== now.getDate() ? h("p", { class: "note" }, T("Pour demain, {0}.", P.serve.toLocaleDateString(LOC(), { weekday: "long", day: "numeric" }))) : null,
        row(P.start, T("Commence"), T("Sors les ingrédients, épluche et coupe (≈ {0})", minutes(P.prep))),
        row(P.launch, T("Lance sur le robot"), T("≈ {0}{1}", minutes(P.robotMin), r.stops ? T(", {0} pour toi", stopsTxt) : T(", tout seul"))),
        P.after >= 5 ? row(P.end, T("Finitions"), T("four, repos ou dressage (≈ {0})", minutes(P.after))) : null,
        row(P.serve, T("À table !"), ""));
      box.P = P; box.late = late;
    };
    input.addEventListener("input", draw); draw();
    const ntfyOn = S.settings && S.settings.ntfy && S.settings.ntfy.on;
    const hot = (r.steps || []).some((s) => s.machine && s.machine.tempC >= 80) && r.theme !== "Sucré";
    openSheet(h("h2", null, T("Prêt pour quelle heure ?")), h("p", { class: "muted small" }, r.title), input, box,
      hot ? h("p", { class: "muted small" }, T("Si c'est prêt en avance, l'écran de fin de cuisson proposera de garder au chaud à 60 °C jusqu'à l'heure du repas.")) : null,
      h("p", { class: "muted small" }, T(ntfyOn ? "Tu seras prévenu sur ce téléphone, même verrouillé." : "Rappels sur l'appli ouverte seulement : active « Alertes téléphone verrouillé » dans Réglages pour être prévenu partout.")),
      h("button", { class: "btn primary big", onclick: async (e) => {
        const P = box.P, b = e.currentTarget; if (!P) return;
        const group = "pret-" + r.id.slice(0, 40);
        // le robot n'accepte que des rappels à plus de 30 s : une étape déjà passée n'a pas de rappel
        const rems = [
          { at: P.start.getTime(), title: T("À toi : {0}", r.title), text: T("Pour être prêt à {0} : sors les ingrédients et prépare-les.", hm(P.serve)), group, recipeId: r.id },
          { at: P.launch.getTime(), title: T("Lance « {0} » sur le robot", r.title), text: T("Bol en place, couvercle fermé. Prêt vers {0}.", hm(P.serve)), group, recipeId: r.id }]
          .filter((x) => x.at > Date.now() + 40e3)
          .filter((x, i, a) => i === 0 || x.at - a[0].at >= 60e3);   // deux rappels la même minute : un seul
        b.disabled = true;
        // un seul plan à la fois : les rappels d'une autre recette programmée avant sont annulés
        const old = readyState();
        try {
          if (old && old.group && old.group !== group) await api.post("/api/reminders/delete", { group: old.group });
          await api.post("/api/reminders/delete", { group });
          store.set("ready", null);   // si l'ajout échoue, le bandeau ne montre pas un plan sans rappels
          if (rems.length) await api.post("/api/reminders", { reminders: rems });
          store.set("ready", JSON.stringify({ id: r.id, title: r.title, serve: P.serve.getTime(), start: P.start.getTime(), launch: P.launch.getTime(), group, fired: [] }));
          closeSheet(); toast(box.late || !rems.length ? T("C'est déjà l'heure : commence maintenant, prêt vers {0}", hm(new Date(Date.now() + (P.total + 5) * 60e3))) : T("C'est noté : commence à {0}", hm(P.start))); render();
        } catch (err) { b.disabled = false; if (err.auth) { closeSheet(); pairSheet(() => readySheet(r)); } else toast(err.message); }
      } }, svg(ICON.clock), T("Me prévenir")),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler")));
  }
  function readyBanner(r) {
    const R = readyState(); if (!R || R.id !== r.id || R.serve < Date.now() - 3600e3) return null;
    return h("div", { class: "note good ready-note" }, svg(ICON.clock),
      h("span", null, T("Prêt pour {0} : commence à {1}, lance le robot à {2}.", hm(new Date(R.serve)), hm(new Date(R.start)), hm(new Date(R.launch)))),
      h("button", { class: "btn ghost small", onclick: async () => { try { await api.post("/api/reminders/delete", { group: R.group }); } catch (_) {} store.set("ready", null); toast(T("Rappels annulés")); render(); } }, T("Annuler")));
  }
  // appli ouverte : les rappels s'affichent aussi ici (en plus de ntfy)
  setInterval(() => {
    const R = readyState(); if (!R) return;
    const now = Date.now(); let ch = false;
    for (const [k, t, msg] of [["start", R.start, T("C'est l'heure de commencer « {0} »", R.title)], ["launch", R.launch, T("Lance « {0} » sur le robot", R.title)]])
      if (t <= now && now - t < 30 * 60e3 && !R.fired.includes(k)) { R.fired.push(k); ch = true; toast(msg); beep(2); try { navigator.vibrate && navigator.vibrate([150, 80, 150]); } catch (_) {} }
    if (R.serve < now - 3600e3) { store.set("ready", null); return; }
    if (ch) store.set("ready", JSON.stringify(R));
  }, 15000);

  // ------------------------------------------------------------------ MAINTIEN AU CHAUD (60 °C, réglage fixé par le robot)
  function warmSheet(after) {
    if (!api.token) return pairSheet(() => warmSheet(after));
    const m = (S.robot && S.robot.machine) || {};
    const err = h("p", { class: "err", role: "alert", hidden: true });
    const go = (min) => async (e) => {
      const b = e.currentTarget; b.disabled = true;
      try {
        // pas d'effacement préalable : si le robot refuse, la recette terminée (et « Recette suivante ») reste là
        const run = S.robot && S.robot.run, inBatch = after && run && batchCurrent() === run.recipeId;
        await api.post("/api/warm", { minutes: min }); if (inBatch) batchNext(); closeSheet(); await poll(); location.hash = "#cuisson"; toast(T("Maintien au chaud {0} min", min));
      } catch (x) { b.disabled = false; if (x.auth) { closeSheet(); pairSheet(); } else { err.textContent = x.message; err.hidden = false; } }
    };
    openSheet(h("h2", null, T("Garder au chaud")),
      h("p", { class: "muted" }, T("60 °C, la lame tourne doucement à l'envers pour remuer sans hacher. Le robot refuse si le bol est vide, absent ou le couvercle ouvert.")),
      h("div", { class: "checks" }, [[T("Bol en place"), m.bowl], [T("Couvercle fermé"), !m.lidOpen]].map(([t, ok]) => h("div", { class: ok ? "ok" : "" }, h("i"), ok ? t : T("{0} : à vérifier", t)))),
      h("p", { class: "muted small" }, T("60 minutes au plus : au-delà, un plat perd en goût et en sécurité.")),
      err,
      h("div", { class: "chips wrap" }, [15, 30, 45, 60].map((n) => h("button", { class: "chip", onclick: go(n) }, T("{0} min", n)))),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler")));
  }

  // ------------------------------------------------------------------ HISTORIQUE DU ROBOT
  async function pageHistory() {
    let list = [];
    try { list = (await api.get("/api/history")).history || []; } catch (e) { if (e.auth) { pairSheet(() => render()); } }
    const head = h("header", { class: "top sub" }, backBtn("#cuisson"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Le robot")), h("h1", null, T("Historique"))), robotChip());
    if (!list.length) return [head, h("div", { class: "empty" }, h("b", null, T("Rien encore")), h("span", null, T("Chaque cuisson lancée depuis le téléphone apparaîtra ici : quoi, quand, combien de temps, à quelle température.")))];
    const days = new Map();
    for (const e of list) { const d = new Date(e.start); const k = d.toLocaleDateString(LOC(), { weekday: "long", day: "numeric", month: "long" }); (days.get(k) || days.set(k, []).get(k)).push(e); }
    const dur = (e) => e.end ? Math.max(1, Math.round((new Date(e.end) - new Date(e.start)) / 60e3)) : null;
    const totalMin = list.reduce((a, e) => a + (dur(e) || 0), 0), heated = list.filter((e) => e.maxC >= 60).length;
    return [head,
      h("div", { class: "bt-sum" },
        h("div", null, h("b", { class: "num" }, String(list.length)), h("span", null, list.length > 1 ? T("cuissons") : T("cuisson"))),
        h("div", null, h("b", { class: "num" }, minutes(totalMin) || T("{0} min", 0)), h("span", null, T("de robot"))),
        h("div", null, h("b", { class: "num" }, String(heated)), h("span", null, T("avec chauffe")))),
      [...days.entries()].map(([d, es]) => h("section", { class: "set" }, h("h2", null, d.charAt(0).toUpperCase() + d.slice(1)),
        es.map((e) => h("div", { class: "bt-it" + (e.outcome === "arrêtée" ? " stopped" : "") },
          h("span", { class: "hi-t num" }, hm(new Date(e.start))),
          h("button", { class: "bt-tx", onclick: () => { if (S.byId.has(e.id)) openRecipe(e.id); } },
            h("b", null, e.title.replace(/^Mode manuel · /, T("Manuel · "))),
            h("span", { class: "muted small" }, [dur(e) ? minutes(dur(e)) : T("en cours"), e.maxC >= 30 ? T("jusqu'à {0} °C", e.maxC) : T("sans chauffe"), e.outcome === "arrêtée" ? T("arrêtée avant la fin") : e.outcome ? T("terminée") : ""].filter(Boolean).join(" · "))))))),
      h("div", { class: "cta-space" })];
  }

  // ------------------------------------------------------------------ PRÉPARER À L'AVANCE (pour les repas de la semaine)
  // Ce qui peut se faire le dimanche : épluchages et découpes à la main, hachages au robot (à sec d'abord, pour ne laver
  // le bol qu'une fois), et les bases (sauces, bouillons) qui se gardent.
  async function pagePrep() {
    const W = weekState();
    // plats, entrées et desserts de la semaine
    const recs = [...W.ids, ...(W.starters || []), ...(W.desserts || [])].map((id) => S.byId.get(id)).filter(Boolean);
    const fulls = (await Promise.all(recs.map((r) => prefetch(r.id)))).filter(Boolean);
    const hand = [], chop = [], bases = [];
    // tâches cochées (gardées sur ce téléphone)
    let done; try { done = new Set(JSON.parse(store.get("prepDone") || "[]")); } catch (_) { done = new Set(); }
    const keyOf = (x) => x.r.id + "|" + x.s.text.slice(0, 40);
    for (const r of fulls) {
      r.steps.forEach((s, i) => {
        const t = Guide.norm(s.text);
        if (!s.machine && /eplucher|couper|emincer|laver|peler|tailler|detailler|trancher|rincer/.test(t) && !/servir|four|poele/.test(t)) hand.push({ r, s });
        // hachage à froid au début de la recette, avant toute cuisson : se garde 2 jours au frais
        const firstHeat = r.steps.findIndex((x) => x.machine && (x.machine.tempC || x.machine.program === "rissoler" || x.machine.program === "vapeur"));
        // jamais de viande, poisson ou œuf crus préparés à l'avance (hygiène)
        const raw = /viande|poulet|boeuf|porc|agneau|veau|dinde|poisson|saumon|crevette|oeuf|hache/.test(t);
        if (s.machine && s.machine.program === "manuel" && !s.machine.tempC && s.machine.speed >= 4 && s.machine.seconds <= 30 && (firstHeat < 0 || i < firstHeat) && !raw) chop.push({ r, s, dry: !/eau|lait|creme|huile|bouillon|jus/.test(t) });
      });
      if (/Sauces|bases/i.test(r.plat || "") || /sauce|pesto|bouillon|pate a pizza|pate brisee/.test(r.tN)) bases.push(r);
    }
    chop.sort((a, b) => b.dry - a.dry);
    const row = (x) => h("div", { class: "prep-l" + (done.has(keyOf(x)) ? " done" : "") },
      h("button", { class: "box", "aria-label": T("Fait"), "aria-pressed": String(done.has(keyOf(x))), onclick: (e) => {
        const k = keyOf(x); if (done.has(k)) done.delete(k); else done.add(k); store.set("prepDone", JSON.stringify([...done].slice(-200)));
        const on = done.has(k); e.currentTarget.setAttribute("aria-pressed", String(on)); e.currentTarget.closest(".prep-l").classList.toggle("done", on); } }, svg(ICON.check)),
      h("b", null, Guide.plain(x.s.text)), h("span", { class: "muted small" }, x.r.title + " · " + (x.s.machine ? Guide.describe(x.s.machine) : T("à la main"))),
      x.s.machine ? h("button", { class: "timer-btn", onclick: () => manualSheet(x.r.title, x.s.machine) }, svg(ICON.play), T("Lancer au robot")) : null);
    return [
      h("header", { class: "top sub" }, backBtn("#semaine"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Ma semaine")), h("h1", null, T("Préparer à l'avance"))), robotChip()),
      h("p", { class: "muted" }, T("Une session le week-end pour gagner du temps les soirs de semaine. Range chaque préparation dans une boîte fermée au réfrigérateur : 2 à 3 jours pour les légumes coupés, 3 à 4 jours pour les sauces et bases.")),
      !fulls.length ? h("div", { class: "empty" }, h("b", null, T("Pas encore de repas cette semaine")), h("a", { class: "btn primary small", href: "#semaine" }, T("Choisir mes repas"))) : null,
      hand.length ? h("section", { class: "set" }, h("h2", null, T("1. Éplucher et couper (à la main)")), hand.map(row)) : null,
      chop.length ? h("section", { class: "set" }, h("h2", null, T("2. Hacher au robot")), h("p", { class: "muted small" }, T("Dans cet ordre : les hachages à sec d'abord, pour ne rincer le bol qu'une fois.")), chop.map(row)) : null,
      bases.length ? h("section", { class: "set" }, h("h2", null, T("3. Les bases qui se gardent")), bases.map((r) => h("button", { class: "prep-l link-row", onclick: () => openRecipe(r.id) }, h("b", null, r.title), h("span", { class: "muted small" }, T("à cuisiner entièrement, se garde 3 à 4 jours"))))) : null,
      fulls.length && !hand.length && !chop.length && !bases.length ? h("p", { class: "note" }, T("Les repas de cette semaine se préparent surtout le jour même : rien de particulier à avancer.")) : null,
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ BATCH COOKING
  // plusieurs recettes à la suite, dans l'ordre qui évite de laver le bol ; gardé sur ce téléphone
  function batchState() {
    if (!S.batch) { try { S.batch = JSON.parse(store.get("batch") || "null"); } catch (_) {} }
    S.batch = Object.assign({ sel: [], ids: [], idx: 0, active: false, done: [], at: 0 }, S.batch || {});
    S.batch.sel = S.batch.sel.filter((id, i, a) => S.byId.has(id) && a.indexOf(id) === i);
    return S.batch;
  }
  const saveBatch = () => store.set("batch", JSON.stringify(S.batch));
  // la recette en cours du batch (null si pas de batch lancé)
  const batchCurrent = () => { const B = batchState(); return B.active ? B.ids[B.idx] || null : null; };
  function batchNext() {
    const B = batchState();
    if (!B.done.includes(B.ids[B.idx])) B.done.push(B.ids[B.idx]);
    B.idx++;
    if (B.idx >= B.ids.length) { B.active = false; toast(T("Batch terminé : tout est prêt pour la semaine")); }
    saveBatch();
  }

  function batchAddSheet(B) {
    const W = weekState();
    const week = [...W.ids, ...(W.starters || []), ...(W.desserts || [])];
    const pool = S.recipes.filter(Batch.suitable);
    const list = h("div", { class: "bt-pick" });
    const fill = (q) => {
      const n = norm(q || "").trim();
      const rs = (n ? pool.filter((r) => r.kw.includes(n) || r.tN.includes(n)) : pool.filter((r) => week.includes(r.id) || r.favorite).concat(Batch.suggest(S.recipes)))
        .filter((r, i, a) => !B.sel.includes(r.id) && a.indexOf(r) === i).slice(0, 30);
      fillEl(list, rs.length ? rs.map((r) => h("button", { class: "prep-l link-row", onclick: () => { B.sel.push(r.id); saveBatch(); closeSheet(); render(); } },
        h("b", null, r.title), h("span", { class: "muted small" }, [TL(r.plat), minutes(r.minutes), week.includes(r.id) ? T("dans ma semaine") : r.favorite ? T("favori") : ""].filter(Boolean).join(" · "))))
        : h("p", { class: "muted" }, T("Aucune recette qui se garde ne correspond.")));
    };
    const input = h("input", { type: "search", placeholder: T("Chercher une recette"), "aria-label": T("Chercher une recette"), oninput: (e) => fill(e.target.value) });
    fill("");
    openSheet(h("h2", null, T("Ajouter au batch")), h("p", { class: "muted small" }, T("Seulement des recettes qui se gardent plusieurs jours.")), input, list,
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Fermer")));
  }

  async function pageBatch() {
    const B = batchState();
    if (!B.active && !B.sel.length && !B.seeded) {
      B.seeded = true;
      // départ : les repas de la semaine qui se gardent, sinon une proposition
      const W = weekState();
      const week = [...W.ids, ...(W.starters || []), ...(W.desserts || [])].map((id) => S.byId.get(id)).filter((r) => r && Batch.suitable(r));
      B.sel = (week.length >= 2 ? week : Batch.suggest(S.recipes)).slice(0, 6).map((r) => r.id);
      saveBatch();
    }
    const ids = B.active ? B.ids : B.sel;
    const fulls = (await Promise.all(ids.map((id) => prefetch(id)))).filter(Boolean);
    const P = Batch.plan(fulls);
    // session : une fiche qui ne se charge pas garde sa place (sinon « Lancer » lancerait la recette suivante)
    const items = B.active ? B.ids.map((id) => P.items.find((it) => it.r.id === id) || { r: { id, title: (S.byId.get(id) || {}).title || T("Recette indisponible") }, p: null, missing: true }) : P.items;
    const head = h("header", { class: "top sub" }, backBtn("#semaine"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Ma semaine")), h("h1", null, T("Batch cooking"))), robotChip());
    const keepTxt = (k) => (k.fridge ? T("frigo jusqu'à {0}", Batch.until(k.fridge)) : T("pas au frigo")) + (k.freezer ? T(" · congélation {0} mois", k.freezer) : T(" · pas de congélation"));
    const wash = (b) => b ? h("div", { class: "bt-wash l" + b.level }, svg(b.level === 2 ? ICON.x : ICON.rev), h("span", null, b.text)) : null;

    // ---------- session en cours
    if (B.active) {
      const cur = items[B.idx];
      const row = (it, i) => h("div", { class: "bt-it" + (i < B.idx ? " done" : i === B.idx ? " cur" : "") },
        h("span", { class: "bt-n num" }, i < B.idx ? svg(ICON.check) : String(i + 1)),
        h("button", { class: "bt-tx", onclick: () => openRecipe(it.r.id) }, h("b", null, it.r.title), h("span", { class: "muted small" }, it.missing ? T("fiche introuvable") : T("{0} au robot · {1}", minutes(it.p.robotMin), keepTxt(it.p.keep)))));
      return [head,
        h("p", { class: "eyebrow accent" }, T("Recette {0} sur {1}", Math.min(B.idx + 1, items.length), items.length)),
        cur && cur.missing ? h("section", { class: "bt-now" }, h("h2", null, cur.r.title), h("p", { class: "muted" }, T("Fiche introuvable : la recette a peut-être été supprimée, ou le robot ne répond pas. Réessaie, ou passe-la.")),
          h("div", { class: "btn-row" }, h("button", { class: "btn ghost", onclick: () => render() }, T("Réessayer")), h("button", { class: "btn ghost", onclick: () => { batchNext(); render(); } }, T("Passer")))) : null,
        cur && !cur.missing ? h("section", { class: "bt-now" }, wash(cur.before), h("h2", null, cur.r.title),
          cur.p.keep.note ? h("p", { class: "muted small" }, T("Conservation : {0}.", cur.p.keep.note)) : null,
          h("button", { class: "btn primary big", onclick: () => startFlow(cur.r) }, svg(ICON.play), T("Lancer sur le robot")),
          h("div", { class: "btn-row" }, h("button", { class: "btn ghost", onclick: () => openRecipe(cur.r.id) }, T("Voir la recette")),
            h("button", { class: "btn ghost", onclick: () => { batchNext(); render(); } }, T("Déjà faite")))) : null,
        h("section", { class: "set" }, h("h2", null, T("Le programme")), items.map(row)),
        h("button", { class: "btn ghost", onclick: () => openSheet(h("h2", null, T("Arrêter le batch ?")), h("p", { class: "muted" }, T("Le programme s'arrête. Les plats déjà cuisinés restent faits ; tu pourras en relancer un autre.")),
          h("div", { class: "sheet-actions" }, h("button", { class: "btn danger", onclick: () => { B.active = false; B.idx = 0; B.done = []; saveBatch(); closeSheet(); render(); } }, T("Arrêter le batch")),
            h("button", { class: "btn ghost", onclick: closeSheet }, T("Continuer")))) }, T("Arrêter le batch")),
        h("div", { class: "cta-space" })];
    }

    // ---------- préparation
    const shop = fulls.length ? Courses.shoppingList(fulls) : { groups: [], total: 0 };
    const nLines = shop.groups.reduce((a, g) => a + (g.isPantry ? 0 : g.lines.length), 0);
    const sel = (it) => h("div", { class: "bt-it" },
      h("button", { class: "bt-tx", onclick: () => openRecipe(it.r.id) }, h("b", null, it.r.title),
        h("span", { class: "muted small" }, TL(it.r.plat) + " · " + T("{0} au robot · {1}", minutes(it.p.robotMin), keepTxt(it.p.keep)))),
      h("button", { class: "icon-btn", "aria-label": T("Retirer {0}", it.r.title), onclick: () => { B.sel = B.sel.filter((x) => x !== it.r.id); saveBatch(); render(); } }, svg(ICON.x)));
    return [head,
      h("p", { class: "muted" }, T("Plusieurs recettes à la suite, dans l'ordre qui salit le moins le bol. Tout se garde pour la semaine.")),
      fulls.length >= 2 ? h("div", { class: "bt-sum" },
        h("div", null, h("b", { class: "num" }, minutes(P.robotMin)), h("span", null, T("au robot"))),
        h("div", null, h("b", { class: "num" }, String(fulls.length)), h("span", null, T("recettes"))),
        h("div", null, h("b", { class: "num" }, String(P.washes)), h("span", null, T(P.washes > 1 ? "lavages du bol" : "lavage du bol")))) : null,
      h("section", { class: "set" }, h("h2", null, T("Dans cet ordre")),
        P.items.flatMap((it) => [wash(it.before), sel(it)].filter(Boolean)),
        h("div", { class: "btn-row" },
          B.sel.length < 8 ? h("button", { class: "btn ghost small", onclick: () => batchAddSheet(B) }, svg(ICON.plus), T("Ajouter")) : null,
          h("button", { class: "btn ghost small", onclick: () => { B.sel = Batch.suggest(S.recipes).map((r) => r.id); saveBatch(); render(); } }, svg(ICON.dice), T("Autre proposition")))),
      nLines ? h("details", { class: "set bt-shop" }, h("summary", null, h("b", null, T("Courses pour le batch")), h("span", { class: "muted small" }, T(" · {0} articles · ≈ {1}", nLines, Courses.euro(shop.total)))),
        shop.groups.map((g) => h("div", null, h("p", { class: "eyebrow" }, g.title), ...g.lines.map((L) => h("p", { class: "small" }, TL(L.label) + (L.qty ? " · " + L.qty : "")))))) : null,
      h("p", { class: "muted small" }, T("Laisse refroidir chaque plat (moins de 2 h), puis en boîte fermée au réfrigérateur. Une étiquette avec la date évite de deviner.")),
      h("div", { class: "cta-space" }),
      h("div", { class: "cta-bar" }, h("div", { class: "inner" }, h("button", { class: "btn primary big", disabled: fulls.length < 2, onclick: () => {
        Object.assign(B, { ids: P.items.map((it) => it.r.id), idx: 0, active: true, done: [], at: Date.now() }); saveBatch(); render();
      } }, svg(ICON.play), fulls.length < 2 ? T("Choisis au moins 2 recettes") : T("Commencer le batch"))))];
  }

  // ------------------------------------------------------------------ STATISTIQUES
  async function pageStats() {
    const made = [];
    for (const [id, n] of Object.entries(S.notes)) for (const d of n.made || []) if (S.byId.has(id)) made.push({ r: S.byId.get(id), d: new Date(d) });
    made.sort((a, b) => b.d - a.d);
    const now = new Date(), d30 = new Date(now - 30 * 864e5);
    const last30 = made.filter((x) => x.d >= d30);
    // coût et calories des 30 derniers jours (fiches complètes chargées à la demande)
    const fulls = await Promise.all([...new Set(last30.map((x) => x.r.id))].slice(0, 40).map((id) => prefetch(id)));
    const byId = new Map(fulls.filter(Boolean).map((f) => [f.id, f]));
    let euros = 0, kcal = 0, kcalN = 0;
    for (const x of last30) { const f = byId.get(x.r.id); if (f) { euros += Courses.recipeCost(f).euros; if (f.nutrition) { kcal += f.nutrition.kcal; kcalN++; } } }
    const count = (key) => { const m = new Map(); for (const x of made) m.set(key(x), (m.get(key(x)) || 0) + 1); return [...m.entries()].sort((a, b) => b[1] - a[1]); };
    const months = Array.from({ length: 6 }, (_, i) => { const d = new Date(now.getFullYear(), now.getMonth() - 5 + i, 1); return [d.toLocaleDateString(LOC(), { month: "short" }).replace(/\.$/, ""), made.filter((x) => x.d.getMonth() === d.getMonth() && x.d.getFullYear() === d.getFullYear()).length]; });
    const maxM = Math.max(1, ...months.map((m) => m[1]));
    const bars = (rows) => { const max = Math.max(1, ...rows.map((r) => r[1])); return h("div", { class: "hbars" }, rows.slice(0, 6).map(([l, n]) => h("div", { class: "hb" }, h("span", { class: "hl" }, l), h("span", { class: "ht" }, h("i", { style: { width: Math.round(100 * n / max) + "%" } })), h("b", { class: "num" }, n)))); };
    return [
      h("header", { class: "top sub" }, backBtn("#reglages"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Bae best bae cuisine")), h("h1", null, T("Statistiques"))), robotChip()),
      !made.length ? h("div", { class: "empty" }, h("b", null, T("Pas encore de données")), h("span", null, T("Chaque recette menée au bout par le robot (ou marquée « Je l'ai faite ») s'ajoute ici : nombre de repas, coût, calories, cuisines préférées.")),
        h("a", { class: "btn primary small", href: "#recettes" }, T("Choisir une recette"))) : null,
      made.length ? h("div", { class: "kpis" },
        h("div", null, h("b", { class: "num" }, made.length), h("span", null, T("plats cuisinés"))),
        h("div", null, h("b", { class: "num" }, last30.length), h("span", null, T("ces 30 derniers jours"))),
        h("div", null, h("b", { class: "num" }, "≈ " + Courses.euro(euros)), h("span", null, T("d'ingrédients sur 30 jours (estimé)"))),
        h("div", null, h("b", { class: "num" }, kcalN ? Math.round(kcal / kcalN) + " kcal" : "—"), h("span", null, T("en moyenne par portion")))) : null,
      made.length ? h("section", { class: "set" }, h("h2", null, T("Par mois")), h("div", { class: "vbars" }, months.map(([l, n]) => h("div", { class: "vb" }, h("b", { class: "num" }, n || ""), h("span", { class: "vt" }, h("i", { style: { height: Math.round(100 * n / maxM) + "%" } })), h("span", null, l))))) : null,
      made.length ? h("section", { class: "set" }, h("h2", null, T("Tes plats préférés")), bars(count((x) => x.r.title))) : null,
      made.length ? h("section", { class: "set" }, h("h2", null, T("Tes cuisines")), bars(count((x) => TL(x.r.cuisine)))) : null,
      made.length ? h("section", { class: "set" }, h("h2", null, T("Dernièrement")), made.slice(0, 5).map((x) => h("button", { class: "prep-l link-row", onclick: () => openRecipe(x.r.id) }, h("b", null, x.r.title), h("span", { class: "muted small" }, x.d.toLocaleDateString(LOC(), { weekday: "long", day: "numeric", month: "long" }))))) : null,
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ MODE ENFANT : badges
  function kidBadges() {
    const made = Object.entries(S.notes).filter(([id, n]) => n.made && n.made.length && S.byId.has(id));
    const count = made.reduce((t, [, n]) => t + n.made.length, 0);
    const cuisines = new Set(made.map(([id]) => S.byId.get(id).cuisine)).size;
    const sweets = made.filter(([id]) => S.byId.get(id).theme === "Sucré").length;
    const B = [["Premier plat", count >= 1, "1 recette"], ["Apprenti chef", count >= 5, "5 recettes"], ["Chef", count >= 15, "15 recettes"],
      ["Pâtissier", sweets >= 3, "3 desserts"], ["Globe-trotter", cuisines >= 3, "3 cuisines"]];
    return h("section", { class: "badges" }, h("h2", null, T("Mes badges")), h("div", { class: "bgrid" }, B.map(([l, ok, how]) =>
      h("div", { class: "badge" + (ok ? " got" : "") }, svg(ICON.star), h("b", null, T(l)), h("span", null, ok ? T("Obtenu") : T(how))))));
  }
  const adultNeeded = (s) => (s.machine && ((s.machine.tempC || 0) >= 60 || /vapeur|rissoler|turbo/.test(s.machine.program))) || /four|enfourn|couteau|couper|poele|friture|frire|chaud|bouillant|\d{3}\s*°/.test(Guide.norm(s.text));

  // ------------------------------------------------------------------ RÉGIME (sans porc, halal, végétarien…)
  function dietLabel() {
    const d = (S.diet || []).map((id) => { const x = Courses.DIETS.find((y) => y.id === id); return x ? T(x.label) : ""; }).filter(Boolean);
    return d.length ? d.join(", ") : T("aucun");
  }
  function dietButton() {
    const ex = (S.exclude || []).length;
    return h("a", { class: "diet-btn" + ((S.diet || []).length || ex ? " on" : ""), href: "#profil" }, svg(ICON.shield), h("span", null, T("Régime : {0}", ""), h("b", null, dietLabel()), ex ? T(ex > 1 ? " · {0} aliments exclus" : " · {0} aliment exclu", ex) : ""));
  }
  function dietSheet() {
    const draft = new Set(S.diet || []);
    const count = h("span", { class: "muted small" });
    const refresh = () => { const n = S.all.filter((r) => Courses.dietOK(r, [...draft])).length; count.textContent = T("{0} recettes possibles", n.toLocaleString(LOC())); };
    openSheet(h("h2", null, T("Mon régime")),
      h("p", { class: "muted" }, T("Appliqué partout : recettes, idées, semaine. Les recettes qui ne conviennent pas sont masquées.")),
      h("div", { class: "diets" }, Courses.DIETS.map((d) => h("label", { class: "toggle", for: "diet-" + d.id },
        h("input", { type: "checkbox", id: "diet-" + d.id, checked: draft.has(d.id), onchange: (e) => { if (e.target.checked) draft.add(d.id); else draft.delete(d.id); refresh(); } }),
        h("span", null, h("b", null, T(d.label)), d.note ? h("span", { class: "muted small" }, " · " + T(d.note)) : null)))),
      h("div", { class: "sheet-actions" }, count,
        h("button", { class: "btn primary", onclick: () => { S.diet = [...draft]; store.set("diet", JSON.stringify(S.diet)); shareDiet(); applyDiet(); closeSheet(); render(); toast(T("Régime : {0}", dietLabel())); } }, T("Enregistrer")),
        h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler"))));
    refresh();
  }

  // ------------------------------------------------------------------ SEMAINE : repas + liste de courses
  const DAYS = ["Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche"];
  function weekState() {
    if (!S.week) { try { S.week = JSON.parse(store.get("week") || "null"); } catch (_) {} }
    S.week = Object.assign({ n: 5, people: 2, maxMin: 0, ids: [], locked: [], seed: 1, checked: [], themes: [], course: { entree: false, dessert: false }, starters: [], desserts: [] }, S.week || {});
    S.week.course = Object.assign({ entree: false, dessert: false }, S.week.course || {});
    return S.week;
  }
  // la semaine et la liste de courses sont gardées par le robot : tous les téléphones voient la même, cochée en direct
  let weekPost = null;
  const saveWeek = () => {
    store.set("week", JSON.stringify(S.week));
    clearTimeout(weekPost);
    weekPost = setTimeout(() => api.post("/api/week", { week: S.week }).catch((e) => { if (!saveWeek.warned) { saveWeek.warned = true; toast(e.auth ? T("Appaire ce téléphone pour partager la liste") : e.message); } }), 250);
  };
  function proposeWeek(keepLocked) {
    const W = weekState();
    W.seed = (Date.now() & 0xffffff) | 1;
    const res = Courses.planWeek(S.recipes, { n: W.n, seed: W.seed, maxMin: W.maxMin, locked: keepLocked ? W.locked : [], kcalMax: W.healthy ? dinnerKcal() : 0, themes: W.themes });
    W.ids = res.recipes.map((r) => r.id); if (!keepLocked) W.locked = [];
    W.starters = []; W.desserts = []; fillCourses(W);
    W.checked = []; saveWeek();
  }
  // entrées et desserts : un par soir quand ils sont demandés ; ceux déjà choisis sont gardés
  function fillCourses(W) {
    const mains = W.ids.map((id) => S.byId.get(id)).filter(Boolean);
    for (const [kind, key] of [["entree", "starters"], ["dessert", "desserts"]]) {
      const keep = (W[key] || []).filter((id) => S.byId.has(id) && okFor(S.byId.get(id))).slice(0, W.n);
      W[key] = !W.course[kind] ? [] : keep.length >= W.n ? keep
        : Courses.pickCourses(S.recipes, kind, W.n, { keep, mains, themes: W.themes, seed: W.seed }).map((r) => r.id);
    }
  }
  async function pageWeek() {
    const W = weekState();
    // repas qui ne conviennent plus (régime changé) retirés, puis semaine complétée sans toucher aux repas gardés
    W.ids = W.ids.filter((id) => S.byId.has(id) && okFor(S.byId.get(id)));
    W.locked = W.locked.filter((id) => W.ids.includes(id));
    if (W.ids.length < W.n && S.recipes.length) {
      const res = Courses.planWeek(S.recipes, { n: W.n, seed: (Date.now() & 0xffffff) | 1, maxMin: W.maxMin, locked: W.ids, kcalMax: W.healthy ? dinnerKcal() : 0, themes: W.themes });
      W.ids = res.recipes.map((r) => r.id); saveWeek();
    }
    const wantCourses = (W.course.entree ? W.n : 0) !== (W.starters || []).length || (W.course.dessert ? W.n : 0) !== (W.desserts || []).length;
    if (wantCourses && S.recipes.length) { fillCourses(W); saveWeek(); }
    const recs = W.ids.map((id) => S.byId.get(id)).filter(Boolean);
    const starters = (W.starters || []).map((id) => S.byId.get(id)), desserts = (W.desserts || []).map((id) => S.byId.get(id));
    const allRecs = recs.concat(starters, desserts).filter(Boolean);
    const fulls = (await Promise.all(allRecs.map((r) => prefetch(r.id).then((x) => x || S.full[r.id])))).filter(Boolean);
    const list = Courses.shoppingList(fulls, W.people);
    const stepper = (label, key, min, max) => h("div", { class: "wk-set" }, h("span", null, label),
      h("div", { class: "stepper" }, h("button", { "aria-label": T("Moins"), onclick: () => { W[key] = Math.max(min, W[key] - 1); if (key === "n") { W.ids = W.ids.slice(0, W[key]); W.locked = W.locked.filter((x) => W.ids.includes(x)); } saveWeek(); render(); } }, "−"),
        h("b", { class: "num" }, W[key]),
        h("button", { "aria-label": T("Plus"), onclick: () => { W[key] = Math.min(max, W[key] + 1); saveWeek(); render(); } }, "+")));   // la semaine se complète toute seule au rendu
    const swap = (id) => {
      const res = Courses.planWeek(S.recipes, { n: W.ids.length, seed: (Date.now() & 0xffffff) | 1, maxMin: W.maxMin, locked: W.ids.filter((x) => x !== id), exclude: [id], themes: W.themes });
      const fresh = res.recipes.find((r) => !W.ids.includes(r.id));
      if (fresh) W.ids = W.ids.map((x) => x === id ? fresh.id : x);
      W.checked = []; saveWeek(); render();
    };
    // changer une entrée ou un dessert (garde les autres)
    const swapCourse = (key, kind, id) => {
      const keep = W[key].filter((x) => x !== id);
      const pick = Courses.pickCourses(S.recipes, kind, keep.length + 1, { keep, exclude: W[key], mains: recs, themes: W.themes, seed: (Date.now() & 0xffffff) | 1 });
      const fresh = pick.find((r) => !W[key].includes(r.id));
      if (fresh) W[key] = W[key].map((x) => x === id ? fresh.id : x);
      W.checked = []; saveWeek(); render();
    };
    const courseRow = (label, key, kind, r) => !r ? null : h("div", { class: "wk-course " + kind },
      h("span", { class: "wk-cl" }, T(label)),
      h("button", { class: "wk-ct", onclick: () => openRecipe(r.id) }, h("b", null, r.title), h("span", { class: "muted small" }, minutes(r.minutes))),
      h("button", { class: "icon-btn", "aria-label": T("Changer {0}", T(label).toLowerCase()), onclick: () => swapCourse(key, kind, r.id) }, svg(ICON.swap)));
    // produits frais partagés entre plusieurs repas
    const counts = new Map();
    for (const f of fulls) for (const g of f.ingredients) for (const it of g.items) { const s = Courses.shopOf(it); if (s && !s.pantry && /Fruits et légumes|Crèmerie|Boucherie|Poissonnerie|Frais/.test(s.aisle)) { const set = counts.get(s.label) || new Set(); set.add(f.id); counts.set(s.label, set); } }
    const sharedFresh = [...counts.entries()].filter(([, s]) => s.size > 1).map(([l, s]) => T("{0} ({1} repas)", TL(l), s.size));
    const checked = new Set(W.checked);
    const costPer = recs.length ? list.total / (recs.length * W.people) : 0;
    // avancement des courses : « 12 / 40 pris », mis à jour à chaque case cochée
    const allKeys = () => [...list.groups.flatMap((g) => g.lines.map((L) => L.label)), ...(W.extra || []).map((x) => "+" + x)];
    const nbAll = allKeys().length, nbDone = () => allKeys().filter((k) => checked.has(k)).length;
    return [
      h("header", { class: "top" }, h("div", { class: "left" }, h("h1", null, T("Ma semaine"))), robotChip()),
      // deux onglets : les repas, ou la liste de courses (un seul appui, pas de défilement entre les deux)
      h("div", { class: "seg wk-tabs", role: "tablist" }, [["repas", T("Repas")], ["courses", T("Courses · {0}", list.groups.reduce((n, g) => n + g.lines.length, 0) + (W.extra || []).length)]].map(([k, l]) =>
        h("button", { role: "tab", "aria-selected": String((S.wkTab || "repas") === k), onclick: () => { S.wkTab = k; render(); } }, l))),
      ...((S.wkTab || "repas") === "repas" ? [
      // réglages de la semaine : résumés sur une ligne, détaillés si on la touche
      h("details", { class: "wk-conf", open: S.wkConfOpen || null, ontoggle: (e) => { S.wkConfOpen = e.currentTarget.open; } },
        h("summary", null, h("span", null, h("b", null, T("Réglages")), h("span", { class: "muted small" }, [T("{0} repas", W.n), T("{0} pers.", W.people), W.themes.length ? W.themes.map((id) => { const x = Courses.THEMES.find((t) => t.id === id); return x ? T(x.label) : ""; }).filter(Boolean).join(", ") : T("tous thèmes"), [W.course.entree && T("entrée"), T("plat"), W.course.dessert && T("dessert")].filter(Boolean).join(" + "), W.maxMin ? T("≤ {0} min", W.maxMin) : null, W.healthy ? T("objectifs") : null].filter(Boolean).join(" · "))), svg(ICON.sliders)),

      dietButton(),
      h("div", { class: "wk-settings" }, stepper(T("Repas"), "n", 1, 7), stepper(T("Personnes"), "people", 1, 10)),
      h("label", { class: "toggle", for: "wk-healthy" }, h("input", { type: "checkbox", id: "wk-healthy", checked: !!W.healthy, onchange: (e) => { W.healthy = e.target.checked; W.locked = []; proposeWeek(false); render(); } }),
        h("span", null, h("b", null, T("Respecter nos objectifs. ")), h("span", { class: "muted" }, persons().length ? T("Plats de {0} kcal max par portion. {1}", dinnerKcal(), portionAdvice()) : T("Plats autour de {0} kcal par portion.", dinnerKcal())),
          " ", h("a", { class: "link", href: "#profil" }, persons().length ? T("Mon profil") : T("Calculer mes calories")))),
      h("section", { class: "wk-pref" }, h("h2", null, T("Thèmes de la semaine")),
        h("p", { class: "muted small" }, T(W.themes.length > 1 ? "Les soirs alternent entre tes thèmes." : W.themes.length ? "Les plats suivent ce thème." : "Aucun thème : un peu de tout. Choisis-en un ou plusieurs.")),
        h("div", { class: "chips wrap" }, Courses.THEMES.map((t) => h("button", { class: "chip", "aria-pressed": String(W.themes.includes(t.id)),
          onclick: () => { W.themes = W.themes.includes(t.id) ? W.themes.filter((x) => x !== t.id) : [...W.themes, t.id]; W.locked = []; proposeWeek(false); render(); } }, T(t.label))))),
      h("section", { class: "wk-pref" }, h("h2", null, T("Au menu chaque soir")),
        h("div", { class: "chips wrap" },
          h("button", { class: "chip", "aria-pressed": String(W.course.entree), onclick: () => { W.course.entree = !W.course.entree; W.starters = []; fillCourses(W); W.checked = []; saveWeek(); render(); } }, T("Entrée")),
          h("button", { class: "chip", "aria-pressed": "true", disabled: true, title: T("Le plat est toujours au menu") }, T("Plat")),
          h("button", { class: "chip", "aria-pressed": String(W.course.dessert), onclick: () => { W.course.dessert = !W.course.dessert; W.desserts = []; fillCourses(W); W.checked = []; saveWeek(); render(); } }, T("Dessert")))),
      h("div", { class: "chips" }, [[0, T("Temps : peu importe")], [30, T("≤ {0} min", 30)], [45, T("≤ {0} min", 45)]].map(([v, l]) => h("button", { class: "chip", "aria-pressed": String(W.maxMin === v), onclick: () => { W.maxMin = v; W.locked = []; proposeWeek(false); render(); } }, l))),
      sharedFresh.length ? h("p", { class: "note good" }, T("Repas choisis pour partager les produits frais : {0}. Moins de gaspillage, moins de courses.", sharedFresh.slice(0, 6).join(", "))) : null,
      ),
      h("div", { class: "btn-row" }, h("button", { class: "btn primary", onclick: () => { proposeWeek(true); render(); } }, svg(ICON.dice), T("Autre proposition")),
        h("button", { class: "btn ghost", onclick: () => { proposeWeek(false); render(); } }, T("Tout refaire"))),
      h("a", { class: "week-card", href: "#batch" }, svg(ICON.pot), h("span", { class: "tx" }, h("b", null, batchCurrent() ? T("Batch cooking en cours") : T("Batch cooking")), h("span", null, T("Toutes les recettes à la suite, dans l'ordre qui salit le moins le bol"))), svg(ICON.arrow)),
      h("a", { class: "week-card", href: "#prep" }, svg(ICON.steps), h("span", { class: "tx" }, h("b", null, T("Préparer à l'avance")), h("span", null, T("Épluchages, hachages et bases à faire le week-end"))), svg(ICON.arrow)),
      h("div", { class: "wk-days" }, recs.map((r, i) => {
        const locked = W.locked.includes(r.id);
        const f = S.full[r.id], cost = f ? Courses.recipeCost(f).euros * (W.people / (f.servings || W.people)) : 0;
        return h("div", { class: "wk-day" + (locked ? " locked" : "") },
          h("span", { class: "wk-d" }, DAYS[i] ? T(DAYS[i]) : T("Jour {0}", i + 1)),
          h("button", { class: "wk-rec", onclick: () => openRecipe(r.id) }, h("span", { class: "ph" }, cover(r)),
            h("span", { class: "tx" }, h("b", null, r.title), h("span", { class: "muted small" }, [minutes(r.minutes), TL(r.cuisine), cost ? "≈ " + Courses.euro(cost) : ""].filter(Boolean).join(" · ")))),
          h("div", { class: "wk-act" },
            h("button", { class: "icon-btn" + (locked ? " on" : ""), "aria-label": locked ? T("Ne plus garder ce repas") : T("Garder ce repas"), onclick: () => { W.locked = locked ? W.locked.filter((x) => x !== r.id) : [...W.locked, r.id]; saveWeek(); render(); } }, svg(locked ? ICON.lock : ICON.unlock)),
            h("button", { class: "icon-btn", "aria-label": T("Changer ce repas"), onclick: () => swap(r.id) }, svg(ICON.swap))),
          courseRow("Entrée", "starters", "entree", starters[i]), courseRow("Dessert", "desserts", "dessert", desserts[i]));
      })),
      ] : [
      h("section", { class: "shop" },
        h("div", { class: "shop-h" }, h("div", { class: "shop-t" }, h("h2", null, T("Liste de courses")), h("span", { class: "muted small", id: "shop-done" }, T("{0} / {1} pris", nbDone(), nbAll))), h("div", { class: "tot" }, h("b", { class: "num" }, "≈ " + Courses.euro(list.total)), h("span", { class: "muted small" }, T("≈ {0} / pers. / repas", Courses.euro(costPer))))),
        (() => { const add = h("input", { id: "wk-extra", enterkeyhint: "done", placeholder: T("Ajouter à la liste : papier toilette, café…") });
          add.addEventListener("keydown", (e) => { if (e.key === "Enter" && add.value.trim()) { W.extra = [...(W.extra || []), add.value.trim()]; saveWeek(); render(); } });
          return h("label", { class: "search" }, svg(ICON.plus), add); })(),
        (W.extra || []).length ? h("div", { class: "shop-g" }, h("span", { class: "eyebrow" }, T("Ajouté à la main")), W.extra.map((x) => { const done = checked.has("+" + x);
          return h("div", { class: "shop-l" + (done ? " done" : "") }, h("button", { class: "box", "aria-label": T("Cocher"), onclick: () => { if (checked.has("+" + x)) checked.delete("+" + x); else checked.add("+" + x); W.checked = [...checked]; saveWeek(); render(); } }, svg(ICON.check)),
            h("span", { class: "nm" }, h("b", null, x)), h("button", { class: "icon-btn", "aria-label": T("Retirer"), onclick: () => { W.extra = W.extra.filter((y) => y !== x); saveWeek(); render(); } }, svg(ICON.x))); })) : null,
        h("div", { class: "shop-cols" }, list.groups.map((g) => h("div", { class: "shop-g" }, h("span", { class: "eyebrow" }, g.title),
          g.lines.map((L) => { const key = L.label; const done = checked.has(key);
            return h("button", { class: "shop-l" + (done ? " done" : ""), onclick: (e) => { if (checked.has(key)) checked.delete(key); else checked.add(key); W.checked = [...checked]; saveWeek(); e.currentTarget.classList.toggle("done"); const d = document.getElementById("shop-done"); if (d) d.textContent = T("{0} / {1} pris", nbDone(), nbAll); } },
              h("span", { class: "box" }, svg(ICON.check)),
              h("span", { class: "nm" }, h("b", null, TL(L.label)), h("small", null, L.recipes.length > 1 ? T("{0} repas", L.recipes.length) : L.recipes[0])),
              h("span", { class: "q num" }, L.qty, L.euros ? h("small", null, "≈ " + Courses.euro(L.euros)) : null)); })))),
        h("p", { class: "muted small" }, T(W.people > 1 ? "Quantités additionnées pour {0} personnes. Prix moyens estimés en supermarché, pas relevés en magasin : le total réel dépend des emballages et de l'enseigne." : "Quantités additionnées pour {0} personne. Prix moyens estimés en supermarché, pas relevés en magasin : le total réel dépend des emballages et de l'enseigne.", W.people))),
      ]),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ ROBOT : mode manuel (quand aucune recette ne tourne)
  // ⚠ Pilote moteur et chauffe. Les limites ci-dessous reprennent Safety.kt ; le robot (et le simulateur) les revérifient.
  const TEMPS = [0, 37, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130];
  // Les fonctions du Monsieur Cuisine d'origine, avec leurs noms : rien n'est changé à leur fonctionnement.
  const PROGRAMS = [
    { label: "Manuel", sub: "vitesse, température, durée, sens", set: { program: "manuel", seconds: 60, speed: 3, tempC: 0 } },
    { label: "Turbo", sub: "coups très courts, à froid", set: { program: "turbo", pulses: 3 } },
    { label: "Pétrir", sub: "pâtes à pain, 2 min max", set: { program: "petrir", seconds: 60 } },
    { label: "Rissoler", sub: "faire dorer, 14 min max", set: { program: "rissoler", seconds: 180 } },
    { label: "Cuisson vapeur", sub: "plat vapeur sur le couvercle", set: { program: "vapeur", seconds: 1200 } },
  ];
  // Raccourcis : de simples réglages préparés (tout reste modifiable avant de démarrer)
  const M = (seconds, speed, tempC, more) => Object.assign({ program: "manuel", seconds, speed, tempC: tempC || 0 }, more || {});
  const SHORTCUTS = [
    ["Hacher", [["Oignon", M(5, 5)], ["Ail", M(3, 7)], ["Herbes fraîches", M(4, 7)], ["Carottes", M(5, 5)], ["Râper du parmesan", M(10, 8)], ["Noix, amandes", M(8, 6)], ["Viande crue", M(10, 6)], ["Chapelure (pain sec)", M(15, 8)]]],
    ["Mixer", [["Soupe bien lisse", M(60, 8)], ["Smoothie", M(45, 8)], ["Compote", M(30, 6)], ["Purée pour bébé", M(40, 7)], ["Pâte à crêpes", M(20, 5)], ["Houmous", M(60, 7)]]],
    ["Chauffer", [["Faire revenir oignon et ail", M(180, 1, 120)], ["Réchauffer une soupe", M(300, 2, 90)], ["Chauffer du lait", M(300, 2, 80)], ["Fondre du chocolat", M(180, 2, 50)], ["Fondre du beurre", M(120, 1, 50)], ["Lait à 37 °C (yaourts)", M(300, 1, 37)]]],
    ["Pâtisserie", [["Sucre glace", M(15, 10)], ["Monter des blancs", M(240, 4, 0, { accessory: "whisk" })], ["Crème chantilly", M(90, 4, 0, { accessory: "whisk" })], ["Mélanger une pâte à gâteau", M(30, 4)]]],
    ["Vapeur", [["Légumes", { program: "vapeur", seconds: 1200 }], ["Poisson", { program: "vapeur", seconds: 900 }], ["Riz au panier", { program: "vapeur", seconds: 1080 }], ["Œufs durs", { program: "vapeur", seconds: 840 }]]],
    ["Entretien", [["Prélavage du bol (eau + liquide vaisselle)", M(60, 3, 50)]]],
  ];
  function clampSetting(x) {
    const s = Object.assign({ program: "manuel", seconds: 10, speed: 1, tempC: 0, reverse: false, accessory: "blade", pulses: 0 }, x);
    const notes = [];
    if (s.program === "turbo") { s.pulses = Math.max(1, Math.min(10, s.pulses || 1)); return { s, notes }; }
    s.seconds = Math.max(1, Math.round(s.seconds));
    if (s.program === "petrir" && s.seconds > 120) { s.seconds = 120; notes.push(T("Pétrir : 2 minutes maximum.")); }
    if (s.program === "rissoler" && s.seconds > 840) { s.seconds = 840; notes.push(T("Faire dorer : 14 minutes maximum.")); }
    if (s.seconds > 99 * 60) { s.seconds = 99 * 60; notes.push(T("99 minutes maximum.")); }
    if (s.program === "manuel") {
      s.speed = Math.max(1, Math.min(10, s.speed));
      if (s.accessory === "whisk" && s.speed > 4) { s.speed = 4; notes.push(T("Avec le fouet : vitesse 4 maximum.")); }
      if ((s.tempC > 0 || s.reverse) && s.speed > 3) { s.speed = 3; notes.push(s.tempC > 0 ? T("En chauffant : vitesse 3 maximum (sécurité).") : T("Lame à l'envers : vitesse 3 maximum.")); }
      if (s.speed > 6 && s.seconds > 900) { s.seconds = 900; notes.push(T("Au-dessus de la vitesse 6 : 15 minutes maximum.")); }
    }
    return { s, notes };
  }
  const durTxt = (sec) => sec < 60 ? T("{0} s", sec) : sec % 60 ? T("{0} min {1} s", Math.floor(sec / 60), sec % 60) : T("{0} min", sec / 60);
  const stepSec = (sec, dir) => { const st = sec < 60 ? 5 : sec < 600 ? 30 : 60; return Math.max(5, sec + dir * st); };
  const infoOf = (s) => ({ temp: s.program === "vapeur" ? 100 : s.program === "rissoler" ? 130 : s.tempC, time: s.program === "turbo" ? 0 : s.seconds, speed: s.program === "turbo" ? "T" : s.program === "petrir" ? "P" : s.speed, rev: s.reverse });
  const kindOf = (s) => s.program === "turbo" ? "turbo" : Guide.action(Object.assign({ speed: 0, tempC: 0, seconds: 10 }, s)).kind;

  // Page Robot (refonte 23/11) : tout sur un écran de téléphone, sans défiler.
  // En haut l'état en direct ; puis les 6 fonctions, chacune avec le schéma du vrai robot ; les raccourcis par geste
  // (un appui ouvre la liste du geste) ; le minuteur. Les grands schémas détaillés restent sur l'écran de réglage.
  const FN_SCENE = { manuel: ["chop", { speed: 5, time: 10 }], turbo: ["turbo", { pulses: 3 }], petrir: ["knead", { time: 60 }],
    rissoler: ["saute", { temp: 130, time: 180 }], vapeur: ["steam", { time: 1200 }], nettoyer: ["wash", { time: 60, temp: 50, speed: 3 }] };
  // le schéma seul, recadré sur le bol (sans le panneau de texte) ; immobile ici (pas d'animation sur cette page)
  // rendu 3D du vrai robot (img3d/), recadré sur le bol par le CSS
  const miniScene = (k) => '<img src="img3d/' + FN_SCENE[k][0] + '.webp" alt="" decoding="async" width="800" height="940">';
  function gestureSheet(g) {
    const grp = SHORTCUTS.find(([x]) => x === g) || SHORTCUTS[0];
    openSheet(h("div", { class: "rb-sh-h" }, h("span", { class: "rb-sh-ic", html: icoSvg(SC_ICON[grp[0]] || "") }), h("h2", null, T(grp[0]))),
      h("div", { class: "rb-sh-grid" },
        grp[0] === "Entretien" ? h("a", { class: "sc-btn on", href: "#nettoyage", onclick: closeSheet }, T("Nettoyage pas à pas, avec schémas")) : null,
        grp[0] === "Entretien" ? h("a", { class: "sc-btn on", href: "#historique", onclick: closeSheet }, T("Historique des cuissons")) : null,
        grp[0] === "Chauffer" ? h("button", { class: "sc-btn on", onclick: () => { closeSheet(); warmSheet(false); } }, T("Garder au chaud (60 °C)")) : null,
        grp[1].map(([l, set]) => h("button", { class: "sc-btn", onclick: () => { closeSheet(); manualSheet(l, set); } }, T(l)))),
      h("p", { class: "muted small" }, T("Le réglage s'ouvre prêt : tu peux tout changer avant de démarrer.")),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Fermer")));
  }
  const SC_ICON = {
    Hacher: '<path d="M4 20l9.5-9.5 3 3L7 23"/><path d="M13.5 10.5l5-5a2.1 2.1 0 0 1 3 3l-5 5"/>',
    Mixer: '<path d="M6 3h12l-1.5 10h-9z"/><path d="M8.5 13v3a3.5 3.5 0 0 0 7 0v-3"/><path d="M9 21h6"/>',
    Chauffer: '<path d="M12 3c2.5 3.5 6 5.5 6 10a6 6 0 0 1-12 0c0-2.6 1.5-4 2.6-6.3.9 1.6 1.8 2.6 3 2.6 .4-2 .4-4 .4-6.3z"/>',
    "Pâtisserie": '<path d="M12 13v8"/><path d="M12 13c-3 0-5-3-5-7a5 5 0 0 1 10 0c0 4-2 7-5 7z"/><path d="M12 3v10"/>',
    Vapeur: '<path d="M8 3.5c-1 1.6 1 2.6 0 4.5M12 3c-1 1.6 1 2.6 0 4.5M16 3.5c-1 1.6 1 2.6 0 4.5"/><path d="M4 11h16l-1.6 7.2A2 2 0 0 1 16.4 20H7.6a2 2 0 0 1-2-1.8z"/>',
    Entretien: '<path d="M12 3l1.8 4.6L18.5 9l-4.7 1.4L12 15l-1.8-4.6L5.5 9l4.7-1.4z"/><path d="M18 15l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z"/>',
  };
  const LV_IC = {
    temp: '<path d="M10 14.5V5a2 2 0 1 1 4 0v9.5a4 4 0 1 1-4 0z"/><path d="M12 9v7"/>',
    speed: '<path d="M4.5 16a8 8 0 1 1 15 0"/><path d="M12 13l4-4"/>',
    scale: '<path d="M5 9h14l-1.5 10h-11z"/><path d="M9 9a3 3 0 0 1 6 0"/>',
  };
  const icoSvg = (paths) => '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + paths + "</svg>";
  function pageManual(m) {
    const lv = liveValues(m), net = Math.max(0, m.weightG - (m.tareG || 0));
    // Le « 0 » ne touche plus aux deux pesées du bol vide : c'est un décalage logiciel côté robot.
    const tare = async () => { try { await api.post("/api/tare"); toast(T("Balance remise à zéro")); } catch (e) { if (e.auth) pairSheet(); else toast(e.message); } };
    // écran du robot éteint (refusé pendant une cuisson) ; son bouton rotatif le rallume
    const sleep = async () => { try { await api.post("/api/sleep"); toast(T("Écran du robot en veille")); } catch (e) { if (e.auth) pairSheet(sleep); else toast(e.message); } };
    const TM = [5, 10, 15, 20, 30, 45, 60, 90];
    let tmI = TM.indexOf(S.tmMin || 15); if (tmI < 0) tmI = 2;
    const tmVal = h("b", { class: "num tm-val", "aria-live": "polite" }, minutes(TM[tmI]));
    const tmStep = (d) => () => { tmI = Math.max(0, Math.min(TM.length - 1, tmI + d)); S.tmMin = TM[tmI]; tmVal.textContent = minutes(TM[tmI]); };
    const SHORT = { manuel: "Manuel", turbo: "Turbo", petrir: "Pétrir", rissoler: "Rissoler", vapeur: "Vapeur" };
    const tile = (k, label, sub, attrs) => h(attrs.href ? "a" : "button", Object.assign({ class: "rb-fn", "aria-label": label + " : " + sub }, attrs),
      h("span", { class: "rb-art", html: miniScene(k) }), h("b", null, label));
    const gauge = (ic, name, valEl, extra) => h("div", { class: "rb-g" }, h("span", { class: "rb-gi", html: icoSvg(ic) }),
      h("span", { class: "rb-gt" }, h("span", null, name), valEl), extra || null);
    return [
      h("header", { class: "top" }, h("div", { class: "left" }, h("h1", null, T("Le robot"))),
        h("div", { class: "home-actions" }, h("button", { class: "icon-btn sleep", onclick: sleep, "aria-label": T("Mettre l'écran du robot en veille"), title: T("Veille") }, svg(ICON.power)), robotChip())),
      !m.ready && m.message ? h("p", { class: "note warn" }, m.message) : null,
      h("section", { class: "rb-live", "aria-label": T("État du robot") },
        gauge(LV_IC.temp, T("Bol"), h("b", { class: "num", "data-v": "temp" }, lv.temp)),
        gauge(LV_IC.speed, T("Vitesse"), h("b", { class: "num", "data-v": "speed" }, lv.speed)),
        gauge(LV_IC.scale, T("Balance"), h("b", { class: "num" }, h("span", { "data-v": "net" }, net), " g"),
          h("button", { class: "rb-zero", onclick: tare, "aria-label": T("Remettre la balance à zéro") }, "0"))),
      h("section", { class: "rb-fns", "aria-label": T("Fonctions du robot") },
        PROGRAMS.map((p) => tile(p.set.program, T(SHORT[p.set.program] || p.label), T(p.sub), { onclick: () => manualSheet(p.label, p.set) })),
        tile("nettoyer", T("Nettoyer"), T("pas à pas, avec schémas"), { href: "#nettoyage" })),
      h("section", { class: "rb-gest", "aria-label": T("Raccourcis par geste") },
        SHORTCUTS.map(([g, list]) => h("button", { class: "rb-ge", onclick: () => gestureSheet(g), "aria-label": T(g) + " : " + T(list.length > 1 ? "{0} raccourcis" : "{0} raccourci", list.length) },
          h("span", { class: "rb-gei", html: icoSvg(SC_ICON[g] || "") }), h("span", { class: "rb-gel" }, T(g))))),
      h("div", { class: "tm-row rb-tm" }, h("span", { class: "rb-gi", html: icoSvg('<circle cx="12" cy="13" r="8"/><path d="M12 9v4l2.5 2"/><path d="M9.5 2.5h5"/>') }),
        h("div", { class: "tm-step" }, h("button", { "aria-label": T("Moins long"), onclick: tmStep(-1) }, "−"), tmVal, h("button", { "aria-label": T("Plus long"), onclick: tmStep(1) }, "+")),
        h("button", { class: "btn primary", onclick: () => { const mn = TM[tmI]; startTimer(T("Minuteur {0}", minutes(mn)), mn); } }, T("Minuteur"))),
      devBox(),
    ];
  }

  // ------------------------------------------------------------------ JOURNAL DU ROBOT
  // Tout ce que fait le robot (commandes, étapes, refus de sécurité, incohérences, erreurs du téléphone), filtré en un appui,
  // exportable en fichier texte. Le robot le nettoie seul après la durée choisie.
  const LV = { I: ["Info", ""], A: ["Attention", "warn"], E: ["Erreur", "err"] };
  async function pageJournal() {
    if (!api.token) return [
      h("header", { class: "top sub" }, backBtn("#reglages"), h("div", { class: "left" }, h("h1", null, T("Journal"))), robotChip()),
      h("p", { class: "note" }, T("Le journal n'est visible que depuis un téléphone appairé.")),
      h("button", { class: "btn primary", onclick: () => pairSheet(() => render()) }, T("Appairer ce téléphone"))];
    const J = S.journal || (S.journal = { min: "I", q: "" }); let shown = 30;
    const list = h("div", { class: "jr-list", "aria-live": "polite" });
    const sum = h("p", { class: "muted small jr-sum" });
    const keep = h("div", { class: "chips wrap jr-keep" });
    async function load() {
      let d;
      try { d = await api.get("/api/logs?min=" + J.min + "&max=400&q=" + encodeURIComponent(J.q)); }
      catch (e) { if (e.auth) return render(); fillEl(list, h("p", { class: "note warn" }, e.message)); return; }
      fillEl(sum, T("{0} entrées · {1} · {2} · {3} Ko · nettoyage automatique après {4}",
        d.total.toLocaleString(LOC()),
        T(d.counts.A > 1 ? "{0} alertes" : "{0} alerte", d.counts.A),
        T(d.counts.E > 1 ? "{0} erreurs" : "{0} erreur", d.counts.E),
        d.sizeKB,
        T(d.days > 1 ? "{0} jours" : "{0} jour", d.days)));
      fillEl(keep, h("span", { class: "muted small" }, T("Garder le journal")), [1, 3, 7, 30].map((n) => h("button", { class: "chip", "aria-pressed": String(d.days === n),
        onclick: async () => { try { await api.post("/api/logs/settings", { days: n }); toast(T("Journal gardé {0}", T(n > 1 ? "{0} jours" : "{0} jour", n))); load(); } catch (e) { toast(e.message); } } }, T("{0} j", n))));
      if (!d.entries.length) return fillEl(list, h("p", { class: "muted" }, J.q ? T("Rien ne correspond à « {0} ».", J.q) : T("Rien à afficher pour ce filtre.")));
      fillEl(list, d.entries.slice(0, shown).map((e) => h("div", { class: "jr " + LV[e.level][1] },
        h("span", { class: "jr-t num" }, e.time.slice(8, 10) + "/" + e.time.slice(5, 7) + " " + e.time.slice(11, 19)),
        h("span", { class: "jr-tag" }, (e.level !== "I" ? T(LV[e.level][0]) + " · " : "") + e.tag),
        h("span", { class: "jr-m" }, e.msg))),
        d.entries.length > shown ? h("button", { class: "btn ghost", onclick: () => { shown += 60; load(); } }, T("Voir plus ({0} autres)", d.entries.length - shown)) : null);
    }
    const lvBtn = (k, label) => h("button", { class: "chip", "aria-pressed": String(J.min === k), onclick: (ev) => {
      shown = 30; J.min = k; ev.currentTarget.parentNode.querySelectorAll(".chip").forEach((c) => c.setAttribute("aria-pressed", String(c === ev.currentTarget))); load(); } }, label);
    const q = h("input", { type: "search", placeholder: T("Chercher (ex. refus, couvercle, Turbo)"), value: J.q, "aria-label": T("Chercher dans le journal") });
    let qt = 0;
    q.addEventListener("input", () => { clearTimeout(qt); qt = setTimeout(() => { shown = 30; J.q = q.value.trim(); load(); }, 300); });
    let armed = 0;
    const clearBtn = h("button", { class: "btn ghost" }, T("Effacer"));
    clearBtn.addEventListener("click", async () => {
      // deux appuis (pas de fenêtre système) : le premier arme, le second efface
      if (Date.now() - armed > 4000) { armed = Date.now(); clearBtn.textContent = T("Toucher encore pour effacer"); setTimeout(() => { clearBtn.textContent = T("Effacer"); }, 4000); return; }
      try { await api.post("/api/logs/clear"); toast(T("Journal effacé")); clearBtn.textContent = T("Effacer"); armed = 0; load(); } catch (e) { toast(e.message); }
    });
    async function exportLog() {
      try {
        const res = await fetch("/api/logs/export", { headers: { Authorization: "Bearer " + api.token }, cache: "no-store" });
        if (!res.ok) throw new Error(T("Export impossible ({0})", res.status));
        const name = (/filename="([^"]+)"/.exec(res.headers.get("Content-Disposition") || "") || [])[1] || "journal-robot.txt";
        const blob = await res.blob();
        const url = URL.createObjectURL(blob);
        const a = h("a", { href: url, download: name });
        document.body.appendChild(a); a.click(); a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
        toast(T("Journal exporté : {0}", name));
      } catch (e) { toast(e.message); }
    }
    setTimeout(load, 0);
    return [
      h("header", { class: "top sub" }, backBtn("#reglages"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Réglages")), h("h1", null, T("Journal"))), robotChip()),
      sum,
      h("div", { class: "chips wrap jr-lv", role: "group", "aria-label": T("Niveau") }, lvBtn("I", T("Tout")), lvBtn("A", T("Alertes")), lvBtn("E", T("Erreurs"))),
      h("label", { class: "search jr-q" }, svg(ICON.search), q),
      keep,
      list,
      h("div", { class: "cta-bar clean-bar" }, clearBtn, h("button", { class: "btn primary", onclick: exportLog }, T("Exporter (.txt)"))),
      h("div", { class: "cta-space" }),
    ];
  }

  // ------------------------------------------------------------------ NETTOYAGE GUIDÉ (étapes + schémas)
  // Une seule étape à l'écran ; les étapes robot ouvrent le mode manuel déjà réglé (on démarre soi-même, comme d'habitude).
  const CLEAN = [
    { t: "Verser l'eau savonneuse", d: "Bol en place sur le robot : verse 1 litre d'eau tiède et 2 ou 3 gouttes de liquide vaisselle, puis ferme le couvercle.",
      kind: "add", info: { grams: 1000, labels: ["Eau tiède", "Liquide vaisselle"] } },
    { t: "Lancer le prélavage", d: "1 minute à 50 °C, vitesse 3 : l'eau décolle ce qui reste sur la lame et les parois. Restes collés (pâte, caramel) : relance une fois.",
      kind: "wash", info: { time: 60, temp: 50, speed: 3 }, run: ["Prélavage du bol", M(60, 3, 50)] },
    { t: "Vider le bol", d: "Débranche le robot. Sors le bol par sa poignée et vide l'eau dans l'évier.", kind: "rinse", info: { part: "vider" } },
    { t: "Sortir le bloc lames", d: "Bol retourné, tourne le verrou sous le bol et retire le bloc lames. Tiens-le par le haut, jamais par les lames.",
      kind: "blade", info: { warn: "Lames très coupantes" } },
    { t: "Laver les pièces", d: "Bol, lames, couvercle, gobelet doseur, fouet, spatule et panier vapeur : eau chaude et éponge douce. Retire le joint du couvercle pour le rincer dessous.",
      kind: "rinse", info: {} },
    { t: "Essuyer le robot", d: "Le socle (moteur, écran, balance) : chiffon à peine humide, robot débranché. Jamais sous l'eau.", kind: "wipe", info: {} },
    { t: "Sécher et remonter", d: "Sèche tout, remets le joint, puis le bloc lames bien verrouillé : sans lui, le robot refuse de démarrer.", kind: "hand", info: { part: "remonter" } },
  ];
  function pageCleaning() {
    const n = CLEAN.length, i = Math.max(0, Math.min(n - 1, S.cleanStep || 0)), c = CLEAN[i];
    const go = (k) => { S.cleanStep = k; render(); };
    const cInfo = Object.assign({}, c.info, c.info.labels ? { labels: c.info.labels.map(T) } : null, c.info.warn ? { warn: T(c.info.warn) } : null);
    return [
      h("header", { class: "top sub" }, backBtn("#cuisson"), h("div", { class: "left" }, h("span", { class: "eyebrow" }, T("Entretien")), h("h1", null, T("Nettoyage"))), robotChip()),
      h("ol", { class: "clean-dots", "aria-label": T("Étapes") }, CLEAN.map((x, k) => h("li", null, h("button", { class: k === i ? "on" : k < i ? "done" : "", "aria-label": T("Étape {0} : {1}", k + 1, T(x.t)), "aria-current": k === i ? "step" : null, onclick: () => go(k) }, String(k + 1))))),
      h("section", { class: "clean-step" },
        h("div", { class: "clean-ill", html: Guide.sceneSvg(c.kind, cInfo) }),
        h("div", { class: "clean-tx" }, h("span", { class: "eyebrow" }, T("Étape {0} sur {1}", i + 1, n)), h("h2", null, T(c.t)), h("p", null, T(c.d)),
          c.run ? h("button", { class: "btn primary big", onclick: () => manualSheet(c.run[0], c.run[1]) }, svg(ICON.play), T("Régler le robot")) : null)),
      h("details", { class: "clean-more" }, h("summary", null, T("Odeurs ou traces blanches (calcaire)")),
        h("p", null, T("500 ml d'eau et 2 cuillères à soupe de vinaigre blanc, 5 min à 60 °C, vitesse 2, puis rince à l'eau claire.")),
        h("button", { class: "btn ghost", onclick: () => manualSheet("Détartrage au vinaigre", M(300, 2, 60)) }, T("Régler le robot"))),
      h("div", { class: "cta-bar clean-bar" },
        h("button", { class: "btn ghost", disabled: i === 0, onclick: () => go(i - 1) }, T("Précédent")),
        i < n - 1 ? h("button", { class: "btn primary", onclick: () => go(i + 1) }, T("Étape suivante"))
          : h("button", { class: "btn primary", onclick: () => { S.cleanStep = 0; toast(T("Robot propre")); location.hash = "#cuisson"; } }, T("Terminé"))),
      h("div", { class: "cta-space" }),
    ];
  }

  // ouvrir le mode manuel avec un réglage de départ (fonction d'origine, raccourci, étape de recette)
  function manualSheet(label, preset) { S.manual = { label, preset }; location.hash = "#manuel"; }
  function pageManualSet() {
    const { label, preset } = S.manual || { label: PROGRAMS[0].label, preset: PROGRAMS[0].set };
    let cur = clampSetting(preset).s;
    const body = h("div", { class: "msheet" });
    const err = h("p", { class: "err", role: "alert", hidden: true });
    const hot = h("input", { type: "checkbox", id: "mhot" });
    const start = h("button", { class: "btn primary big" }, svg(ICON.play), T("Démarrer"));
    function draw() {
      const { s, notes } = clampSetting(cur); cur = s;
      const st = (S.robot && S.robot.machine) || {};
      // st.hot est le verdict du robot (Snapshot.hot) : mesure chaude OU contenu presume chaud faute de
      // mesure exploitable. Juge sur st.tempC >= 60, cette page ne proposait jamais la case a cocher sur
      // une base qui annonce 0 °C hors chauffe — le robot refusait, et le telephone n'avait aucun moyen
      // de confirmer. Le texte ne cite une temperature que si c'en est une (tempKnown).
      // Le Turbo sur chaud **présumé** se confirme désormais comme le mixage rapide (robot et page) : le
      // refus sec rendait toute recette à étape Turbo impossible sur une base qui ne mesure rien. Mesuré
      // chaud, en revanche, il reste refusé sec plus bas — un chiffre ne se confirme pas.
      const hotBlend = (((s.program === "manuel" && !s.tempC && s.speed >= 4) || s.program === "petrir") && !!st.hot)
        || (s.program === "turbo" && !!st.hot && st.tempKnown === false);
      const bowlIs = st.tempKnown !== false ? "Le bol est encore à " + st.tempC + " °C. " : "Le bol est présumé chaud : cette base ne mesure pas sa température. ";
      const rows = [];
      if (s.program === "turbo") {
        rows.push(h("div", { class: "mrow" }, h("span", null, T("Impulsions")), h("div", { class: "stepper" },
          h("button", { "aria-label": T("Moins"), onclick: () => { cur.pulses--; draw(); } }, "−"), h("b", { class: "num" }, s.pulses), h("button", { "aria-label": T("Plus"), onclick: () => { cur.pulses++; draw(); } }, "+"))));
        // Mesuré chaud : impossible, point. Présumé chaud : la case à cocher ci-dessous en fait l'affaire.
        if (st.hot && st.tempKnown !== false) rows.push(h("p", { class: "note" },
          T("Turbo impossible : le bol est à {0} °C (60 °C maximum).", st.tempC)));
      } else if (s.program !== "manuel") {
        rows.push(h("div", { class: "mrow" }, h("span", null, T("Durée")), h("div", { class: "stepper" },
          h("button", { "aria-label": T("Moins"), onclick: () => { cur.seconds = stepSec(cur.seconds, -1); draw(); } }, "−"), h("b", { class: "num" }, durTxt(s.seconds)), h("button", { "aria-label": T("Plus"), onclick: () => { cur.seconds = stepSec(cur.seconds, 1); draw(); } }, "+"))));
      }
      if (s.program === "manuel") {
        // les trois réglages du Monsieur Cuisine côte à côte : + au-dessus, − en dessous, rien à faire glisser.
        // La vitesse s'arrête d'elle-même à la limite de sécurité (3 en chauffant ou lame à l'envers, 4 avec le fouet).
        const ti = Math.max(0, TEMPS.indexOf(s.tempC));
        const vmax = s.tempC > 0 || s.reverse ? 3 : s.accessory === "whisk" ? 4 : 10;
        const dial = (name, val, sub, cls, minus, plus, canMinus, canPlus) => h("div", { class: "dial " + (cls || ""), role: "group", "aria-label": name },
          h("span", { class: "dl" }, name),
          h("button", { class: "dp", "aria-label": T("{0} : plus", name), disabled: !canPlus, onclick: plus }, "+"),
          h("b", { class: "num", "aria-live": "polite" }, val), h("span", { class: "ds" }, sub || " "),
          h("button", { class: "dp", "aria-label": T("{0} : moins", name), disabled: !canMinus, onclick: minus }, "−"));
        rows.push(h("div", { class: "dials" },
          dial(T("Temps"), s.seconds < 60 ? String(s.seconds) : Math.floor(s.seconds / 60) + ":" + String(s.seconds % 60).padStart(2, "0"), s.seconds < 60 ? T("secondes") : T("minutes"), "", () => { cur.seconds = stepSec(cur.seconds, -1); draw(); }, () => { cur.seconds = stepSec(cur.seconds, 1); draw(); }, s.seconds > 5, s.seconds < 99 * 60),
          dial(T("Température"), s.tempC ? s.tempC + "°" : T("Froid"), s.tempC ? "°C" : T("sans chauffer"), "hot", () => { cur.tempC = TEMPS[Math.max(0, ti - 1)]; draw(); }, () => { cur.tempC = TEMPS[Math.min(TEMPS.length - 1, ti + 1)]; draw(); }, ti > 0, ti < TEMPS.length - 1),
          dial(T("Vitesse"), (s.reverse ? "↺ " : "") + s.speed, s.speed <= 3 ? T("mélanger") : s.speed <= 6 ? T("hacher") : T("mixer fin"), "", () => { cur.speed = Math.max(1, s.speed - 1); draw(); }, () => { cur.speed = Math.min(vmax, s.speed + 1); draw(); }, s.speed > 1, s.speed < vmax)));
        rows.push(h("div", { class: "chips wrap quickdur" }, [30, 60, 300, 600].map((v) => h("button", { class: "chip", "aria-pressed": String(s.seconds === v), onclick: () => { cur.seconds = v; draw(); } }, durTxt(v)))));
        rows.push(h("div", { class: "opts" },
          h("button", { class: "opt", "aria-pressed": String(!!s.reverse), onclick: () => { cur.reverse = !s.reverse; draw(); } }, svg(ICON.rev), h("span", null, h("b", null, T("Lame à l'envers")), h("small", null, T("remue sans couper")))),
          h("button", { class: "opt", "aria-pressed": String(s.accessory === "whisk"), onclick: () => { cur.accessory = s.accessory === "whisk" ? "blade" : "whisk"; draw(); } }, svg(ICON.whisk), h("span", null, h("b", null, T("Fouet")), h("small", null, T("vitesse 4 max."))))));
      } else if (s.program !== "turbo") {
        rows.push(h("div", { class: "chips" }, [10, 30, 60, 180, 300, 600, 1200].map((v) => h("button", { class: "chip", "aria-pressed": String(s.seconds === v), onclick: () => { cur.seconds = v; draw(); } }, durTxt(v)))));
      }
      if (hotBlend) rows.push(h("label", { class: "toggle", for: "mhot" }, hot, h("span", null,
        h("b", null, s.program === "turbo" ? T("J'autorise le Turbo sur un bol peut-être chaud. ") : T("J'autorise le mixage chaud. ")),
        h("span", { class: "muted" }, bowlIs + T("Bouchon du couvercle en place.")))));
      fillEl(body,
        h("div", { class: "ill mid", html: Guide.sceneSvg(kindOf(s), infoOf(s)) }),
        s.program === "manuel" ? null : h("p", { class: "plain-big" }, s.program === "turbo" ? T(s.pulses > 1 ? "Le robot donne {0} coups de Turbo (lame à fond, une seconde chacun)." : "Le robot donne {0} coup de Turbo (lame à fond, une seconde chacun).", s.pulses) : Guide.describe(s)),
        ...rows,
        notes.length ? h("p", { class: "note" }, notes.join(" ")) : null);
      Guide.observe(body);
      start.onclick = async () => {
        if (hotBlend && !hot.checked) { err.textContent = s.program === "turbo" ? T("Coche l'autorisation du Turbo sur un bol peut-être chaud.") : T("Coche l'autorisation de mixage chaud."); err.hidden = false; return; }
        start.disabled = true;
        try { const done = S.robot && S.robot.run && S.robot.run.phase === "done" && batchCurrent() === S.robot.run.recipeId;
          await api.post("/api/manual", Object.assign({}, cur, { label, hotBlendOk: hotBlend && hot.checked })); if (done) batchNext(); S.cookKey = null; location.hash = "#cuisson"; }
        catch (e) { start.disabled = false; if (e.auth) pairSheet(() => start.click()); else { err.textContent = e.message; err.hidden = false; } }
      };
    }
    draw();
    return [
      h("header", { class: "top sub" }, backBtn("#cuisson"), h("div", { class: "left" }, h("h1", null, T(label))), robotChip()),
      body, err,
      h("p", { class: "muted small" }, T("Couvercle fermé, bol en place. Tu peux mettre en pause ou arrêter à tout moment.")),
      h("div", { class: "cta-bar" }, start),
      h("div", { class: "cta-space" }),
    ];
  }

  // réglage robot d'une étape, modifiable (retour de vador31) : durée, température, vitesse, sens.
  // Les limites (vitesse 3 au plus en chauffant, etc.) sont revérifiées par le robot à l'enregistrement et au lancement.
  function machineEditor(m, redraw) {
    const num = (label, val, min, max, step, set) => h("label", { class: "me-f" }, h("span", null, label),
      h("input", { type: "number", inputmode: "numeric", min, max, step, value: val, onchange: (e) => { let v = Math.round(Number(e.target.value) || 0); v = Math.max(min, Math.min(max, v)); set(v); redraw(); } }));
    const min = Math.floor((m.seconds || 0) / 60), sec = (m.seconds || 0) % 60;
    return h("div", { class: "me" },
      num(T("min"), min, 0, 99, 1, (v) => { m.seconds = v * 60 + ((m.seconds || 0) % 60); }),
      num(T("s"), sec, 0, 59, 1, (v) => { m.seconds = Math.floor((m.seconds || 0) / 60) * 60 + v; }),
      num("°C", m.tempC || 0, 0, 130, 5, (v) => { m.tempC = v === 0 ? 0 : Math.max(37, Math.round(v / 5) * 5); if (m.tempC && m.speed > 3) m.speed = 3; }),
      num(T("Vitesse"), m.speed || 1, 1, 10, 1, (v) => { m.speed = (m.tempC || m.reverse) ? Math.min(3, v) : v; }),
      h("label", { class: "me-f me-c" }, h("input", { type: "checkbox", checked: !!m.reverse, onchange: (e) => { m.reverse = e.target.checked; if (m.reverse && m.speed > 3) m.speed = 3; redraw(); } }), h("span", null, T("Sens inverse"))));
  }

  function settingChips(m) {
    if (m.program === "turbo") return [h("span", null, T("Turbo") + (m.pulses ? " × " + m.pulses : ""))];
    const label = { petrir: T("Pétrir"), vapeur: T("Vapeur"), rissoler: T("Rissoler") }[m.program];
    const sec = m.seconds, dur = durTxt(sec);
    const out = [h("span", null, svg(ICON.clock), dur)];
    if (label) out.unshift(h("span", null, label));
    if (m.tempC) out.push(h("span", { class: "hot" }, m.tempC + " °C"));
    if (m.program === "manuel") out.push(h("span", null, T(m.reverse ? "Inverse {0}" : "Vitesse {0}", m.speed)));
    if (m.accessory === "whisk") out.push(h("span", null, T("Fouet")));
    return out;
  }

  // réglages importés (needsReview) : marqués dans la recette ; le robot retient ceux déjà vérifiés pour cette recette
  // et, au lancement, renvoie lui-même la liste de ceux qui restent (409 + review) : rien à confirmer s'il n'en reste aucun
  // le robot dit s'il demande la vérification des réglages importés (éteinte sur un Connect : rien à comparer)
  function reviewAsked() { return !!(S.robot && S.robot.reviewImported); }
  function toReview(r) { return reviewAsked() ? r.steps.map((s, i) => ({ s, i })).filter((x) => x.s.machine && x.s.needsReview) : []; }
  function startFlow(r) {
    if (!api.token) return pairSheet(() => startFlow(r));
    const st = S.robot || { machine: {} };
    if (st.run) { toast(T("Une cuisson est déjà en cours.")); location.hash = "#cuisson"; return; }
    const hot = h("input", { type: "checkbox", id: "hot-ok" });
    let review = null;   // réglages à vérifier, tels que le robot les a listés (avec leur empreinte)
    const rev = h("input", { type: "checkbox", id: "review-ok" }), reviewBox = h("div", { hidden: true });
    const showReview = (list) => {
      review = list; rev.checked = false; reviewBox.hidden = false;
      reviewBox.replaceChildren(h("div", { class: "note" }, h("b", null, T("Réglages à vérifier")),
        h("p", { class: "muted small" }, T("Ils ont été lus automatiquement dans la recette importée. Compare-les au texte de chaque étape : le robot les enchaînera seul. Une fois vérifiés, ils ne seront plus redemandés pour cette recette.")),
        h("ul", null, list.map((x) => h("li", null, h("b", null, T("Étape {0} : ", x.step + 1)), settingChips(x.setting).map((c) => c.textContent).join(" · "), x.text ? h("span", { class: "muted small" }, " — " + Guide.plain(x.text).slice(0, 140)) : null)))),
        h("label", { class: "toggle", for: "review-ok" }, rev, h("span", null, h("b", null, T("J'ai vérifié ces réglages.")))));
    };
    const err = h("p", { class: "err", role: "alert", hidden: true });
    const first = r.steps[0];
    const checks = [["Robot prêt", st.machine.ready], ["Bol en place", st.machine.bowl], ["Couvercle fermé", !st.machine.lidOpen]];
    openSheet(
      h("h2", null, r.title),
      h("div", { class: "checks" }, checks.map(([t, ok]) => h("div", { class: ok ? "ok" : "" }, h("i"), ok ? T(t) : T("{0} : à vérifier", T(t))))),
      h("p", { class: "muted" }, first && (first.stop === "add" || first.stop === "hand")
        ? T("Le robot va d'abord te demander : « {0} ». Il démarre tout seul quand le couvercle est fermé.", first.text)
        : T("Le robot sonne puis démarre 5 secondes après. Tu peux annuler pendant le décompte.")),
      h("p", { class: "muted small" }, T("Tu suis tout depuis ce téléphone : il sonne à chaque arrêt.")),
      r.hotBlend ? h("label", { class: "toggle", for: "hot-ok" }, hot, h("span", null, h("b", null, T("J'autorise le mixage chaud. ")), h("span", { class: "muted" }, T("La recette mixe un contenu à plus de 60 °C. La vitesse montera progressivement, gobelet en place.")))) : null,
      reviewBox,
      err,
      h("button", { class: "btn primary big", onclick: async () => {
        if (review && !rev.checked) { err.textContent = T("Vérifie les réglages importés, puis coche la case."); err.hidden = false; return; }
        if (r.hotBlend && !hot.checked) { err.textContent = T("Coche l'autorisation de mixage chaud pour lancer cette recette."); err.hidden = false; return; }
        const body = { id: r.id, hotBlendOk: !!(r.hotBlend && hot.checked), scale: factorOf(r) };
        if (review) Object.assign(body, { reviewOk: true, reviewed: review.map((x) => x.print) });
        try { await api.post("/api/cook", body); closeSheet(); await poll(); location.hash = "#cuisson"; }
        catch (e) {
          if (e.auth) { closeSheet(); pairSheet(() => startFlow(r)); return; }
          // le robot liste les réglages encore à vérifier (premier lancement, ou réglage changé par la synchro)
          if (e.data && Array.isArray(e.data.review) && e.data.review.length) { showReview(e.data.review); err.textContent = T("Vérifie ces réglages importés, coche la case, puis relance."); err.hidden = false; return; }
          err.textContent = e.message; err.hidden = false;
        }
      } }, svg(ICON.play), T("Lancer")),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Annuler")));
  }

  // ------------------------------------------------------------------ CUISSON
  function control(action, extra) {
    return async (ev) => {
      const b = ev && ev.currentTarget; if (b) { b.disabled = true; b.classList.add("busy"); }
      try { await api.post("/api/control", Object.assign({ action }, extra || {})); if (!live.connected) await poll(); }
      catch (e) { if (b) { b.disabled = false; b.classList.remove("busy"); } if (e.auth) pairSheet(); else toast(e.message); }
    };
  }
  function confirmStop() {
    openSheet(h("h2", null, T("Arrêter la cuisson ?")), h("p", { class: "muted" }, T("Le moteur et la chauffe s'arrêtent tout de suite. La recette sera abandonnée.")),
      h("button", { class: "btn danger", onclick: () => { closeSheet(); control("stop")(); } }, svg(ICON.stop), T("Arrêter")),
      h("button", { class: "btn ghost", onclick: closeSheet }, T("Continuer la cuisson")));
  }

  function pageCook() {
    const st = S.robot;
    const rawRun = st && st.run;
    const hasOrig = !!(rawRun && (rawRun.origTitle || rawRun.origText));
    if (!hasOrig) {
      S.showOrigCook = false;
    } else if (S.origCookRun !== rawRun.startedAt) {
      S.showOrigCook = false;
      S.origCookRun = rawRun.startedAt;
    }
    const orig = hasOrig && !!S.showOrigCook;
    const headTitle = rawRun ? (orig && rawRun.origTitle ? rawRun.origTitle : (/^Mode manuel/.test(rawRun.title) ? T("Mode manuel") : rawRun.title)) : T("Le robot");
    const head = h("header", { class: "top" }, h("div", { class: "left" }, h("span", { class: "eyebrow" }, rawRun ? T("Cuisson") : "Bae Cuisine"), h("h1", null, headTitle)), robotChip());
    if (!S.online || !st) return [head, h("div", { class: "empty" }, h("b", null, T("Robot injoignable")), h("span", null, T("Le téléphone doit être sur le Wi-Fi de la maison.")))];
    const m = st.machine, run = st.run;
    const lv = liveValues(m);
    const live = h("div", { class: "live" },
      h("div", null, h("b", { class: "num", "data-v": "temp" }, lv.temp), h("span", null, T("bol"))),
      h("div", null, h("b", { class: "num", "data-v": "speed" }, lv.speed), h("span", null, T("vitesse"))),
      h("div", null, h("b", { class: "num", "data-v": "weight" }, lv.weight), h("span", null, T("balance"))));
    if (!run) return pageManual(m);
    if (false) return [head, h("div", { class: "phase idle" }, h("div", { class: "what" }, m.ready ? T("Prêt à cuisiner") : T("Pas prêt")),
      h("p", { class: "muted" }, m.ready ? T("Choisis une recette et appuie sur « Lancer sur le robot ».") : m.message || ""), live,
      h("a", { class: "btn primary", href: "#recettes" }, T("Choisir une recette"))), devBox()];

    const runText = orig && run.origText ? run.origText : run.text;
    const runNext = orig && run.origNext != null ? run.origNext : run.next;
    const runFinish = orig && run.origFinish ? run.origFinish : run.finish;
    const runAddLabel = orig && run.origAddLabel != null ? run.origAddLabel : (run.add && run.add.label);
    const runNextStopText = run.nextStop ? (orig && run.nextStop.origText ? run.nextStop.origText : run.nextStop.text) : "";
    const timeline = h("div", { class: "timeline", "aria-label": T("Étape {0} sur {1}", run.step + 1, run.steps) },
      Array.from({ length: run.steps }, (_, i) => h("i", { class: i < run.step ? "d" : i === run.step ? "c" : "" })));
    const box = h("div", { class: "phase " + run.phase });
    const ph = run.phase;
    let bar = null;
    if (ph === "cooking" || ph === "starting") {
      const p = run.stepMs ? Math.round(100 * (1 - run.remainingMs / run.stepMs)) : 0;
      addTo(box, run.steps > 1 ? h("span", { class: "eyebrow" }, T("Étape {0} sur {1}", run.step + 1, run.steps) + (run.chained > 1 ? " · " + T("{0} réglages enchaînés", run.chained) : "")) : null,
        run.setting ? h("div", { class: "ill mid", html: Guide.sceneSvg(Guide.action(run.setting).kind, { temp: run.setting.tempC || (run.setting.program === "vapeur" ? 100 : run.setting.program === "rissoler" ? 130 : 0), time: run.setting.seconds, speed: run.setting.program === "turbo" ? "T" : run.setting.speed, rev: run.setting.reverse }) }) : null,
        h("div", { class: "what" }, Guide.plain(runText)),
        // le réglage est déjà écrit à côté du schéma : pas de phrase ni de puces en plus
        h("div", { class: "bigring", "data-v": "ring", style: { "--p": p } }, h("div", null, h("b", { class: "num", "data-v": "remain" }, clock(run.remainingMs)), h("span", { class: "muted small" }, T("restant · rien à faire")))),
        live);
      // Pause et Stop toujours visibles, en bas, sans défiler
      bar = h("div", { class: "cta-bar" }, h("div", { class: "inner btn-row" }, h("button", { class: "btn ghost big", onclick: control("pause") }, svg(ICON.pause), T("Pause")), h("button", { class: "btn danger big", onclick: confirmStop }, svg(ICON.stop), T("Stop"))));
    } else if (ph === "add" || ph === "hand") {
      const a = run.add;
      const frRaw = S.full[run.recipeId], fr = recipeView(frRaw, orig), st = fr && fr.steps[run.step];
      if (!frRaw) prefetch(run.recipeId).then(() => { S.cookKey = null; if (route().name === "cuisson") render(); });
      // le titre du schéma dit déjà « Ajouter » / « À toi » : pas d'étiquette en plus
      addTo(box, st ? null : h("span", { class: "eyebrow accent" }, ph === "add" ? T("À toi · ajout") : T("À toi")),
        st ? (() => { const sc = Guide.scene(st, fr); return h("div", { class: "ill mid", html: Guide.sceneSvg(sc.kind, sc.info) }); })() : null,
        h("div", { class: "what" }, Guide.plain(runText)),
        st ? ingChips(fr, st) : null,
        h("p", { class: "plain-big" }, ph === "add" ? T("Ouvre le couvercle, ajoute, referme : le robot repart tout seul. Ou touche « C'est ajouté ».") : T("Fais-le, puis touche « C'est fait ».")));
      if (a && a.grams) {
        const got = Math.max(0, m.weightG - a.startWeight), ok = got >= a.grams * 0.95;
        addTo(box, h("div", { class: "weigh" }, h("div", { class: "val num" }, h("span", { "data-v": "got" }, got), " ", h("small", null, "/ " + a.grams + " g" + (runAddLabel ? " " + runAddLabel.toLowerCase() : ""))),
          h("div", { class: "bar" + (ok ? " ok" : ""), "data-v": "bar" }, h("i", { style: { width: Math.min(100, Math.round(100 * got / a.grams)) + "%" } })),
          h("p", { class: "muted small", "data-v": "weighmsg", "aria-live": "polite" }, ok ? T("C'est le bon poids : referme le couvercle") : got > 0 ? T("Encore {0} g", Math.max(0, Math.round(a.grams - got))) : T("Verse directement dans le bol posé sur le robot"))));
      }
      if (ph === "add") addTo(box, h("div", { class: "checks" },
        h("div", { class: run.lidCycled ? "ok" : "" }, h("i"), run.lidCycled ? T("Couvercle ouvert puis refermé") : m.lidOpen ? T("Couvercle ouvert : ajoute, puis referme") : T("Ouvre le couvercle pour ajouter")),
        a && a.grams ? (() => { const g = Math.max(0, m.weightG - a.startWeight), okW = g >= a.grams * 0.95;
          return h("div", { class: okW ? "ok" : "" }, h("i"), okW ? T("Poids atteint") : T("Poids : encore {0} g", Math.round(a.grams - g))); })() : null));
      if (run.timerMinutes && ph === "hand") addTo(box, h("button", { class: "btn ghost", onclick: control("timer", { minutes: run.timerMinutes }) }, svg(ICON.clock), T("Minuteur {0}", minutes(run.timerMinutes))));
      if (runNext) addTo(box, h("p", { class: "muted small" }, T("Ensuite : {0}", runNext)));
      // étape facultative (« si nécessaire », « sinon »…) : on peut la sauter sans lancer son réglage
      const optional = /si n[ée]cessaire|si besoin|sinon|le cas échéant|if needed|if necessary|otherwise|optionally|falls nötig|bei Bedarf|sonst|gegebenenfalls/i.test(run.text || "");
      if (optional) addTo(box, h("button", { class: "btn ghost", onclick: control("skip") }, svg(ICON.next), T("Passer cette étape")));
      bar = h("div", { class: "cta-bar" }, h("div", { class: "inner two" },
        h("button", { class: "btn danger big", onclick: confirmStop }, svg(ICON.stop), T("Stop")),
        h("button", { class: "btn primary big", onclick: control("added") }, svg(ICON.check), ph === "add" ? T("C'est ajouté") : T("C'est fait"))));
    } else if (ph === "countdown") {
      addTo(box, h("span", { class: "eyebrow" }, T("Reprise automatique")), h("div", { class: "what" }, T("Le robot repart")),
        h("div", { class: "bigring count", "data-v": "ring", style: { "--p": 100 - (run.countdown / 5) * 100 } }, h("div", null, h("b", { class: "num", "data-v": "count" }, run.countdown), h("span", { class: "muted small" }, T("secondes")))),
        runNext ? h("p", { class: "muted" }, runNext) : null,
        h("button", { class: "btn ghost", onclick: control("wait") }, T("Attendre")));
      bar = h("div", { class: "cta-bar" }, h("div", { class: "inner" }, h("button", { class: "btn danger big", onclick: confirmStop }, svg(ICON.stop), T("Stop"))));
    } else if (ph === "timer") {
      const p = run.stepMs ? Math.round(100 * (1 - run.remainingMs / run.stepMs)) : 0;
      addTo(box, h("span", { class: "eyebrow" }, T("Minuteur")), h("div", { class: "what" }, runText),
        h("div", { class: "bigring", "data-v": "ring", style: { "--p": p } }, h("div", null, h("b", { class: "num", "data-v": "remain" }, clock(run.remainingMs)), h("span", { class: "muted small" }, T("restant")))),
        h("button", { class: "btn ghost", onclick: control("added") }, T("Passer")));
    } else if (ph === "paused") {
      addTo(box, h("span", { class: "eyebrow" }, T("En pause")), h("div", { class: "what" }, runText), live);
      bar = h("div", { class: "cta-bar" }, h("div", { class: "inner two" }, h("button", { class: "btn danger big", onclick: confirmStop }, svg(ICON.stop), T("Stop")), h("button", { class: "btn primary big", onclick: control("resume") }, svg(ICON.play), T("Reprendre"))));
    } else if (ph === "done") {
      // recette d'un batch : on enchaîne sur la suivante (consigne de bol comprise)
      const inBatch = batchCurrent() === run.recipeId;
      const B = inBatch ? batchState() : null, nextId = inBatch ? B.ids[B.idx + 1] : null, nextR = nextId && S.byId.get(nextId);
      addTo(box, h("span", { class: "eyebrow ok" }, T("Terminé")), h("div", { class: "what" }, T("C'est prêt")),
        (runFinish || []).length ? h("div", { class: "upnext" }, h("b", null, T("Pour finir")), ...(runFinish.map((t) => h("p", { class: "muted" }, t)))) : null,
        (() => { const R = readyState(); const early = R && R.id === run.recipeId && R.serve - Date.now() > 10 * 60e3;
          const fr = S.full[run.recipeId], hotDish = fr && fr.theme !== "Sucré" && (fr.steps || []).some((s) => s.machine && s.machine.tempC >= 80);
          return hotDish ? h("button", { class: "btn ghost", onclick: () => warmSheet(true) }, svg(ICON.clock), early ? T("Garder au chaud jusqu'à {0}", hm(new Date(R.serve))) : T("Garder au chaud (60 °C)")) : null; })(),
        inBatch ? h("div", { class: "upnext" }, h("span", { class: "eyebrow" }, T("Batch · {0} sur {1}", B.idx + 1, B.ids.length)), h("p", null, nextR ? T("Ensuite : {0}", nextR.title) : T("C'était la dernière recette du batch."))) : null,
        // le batch n'avance que si le robot a bien libéré la recette terminée
        inBatch ? h("button", { class: "btn primary big", onclick: async (e) => {
          const b = e.currentTarget; b.disabled = true;
          try { await api.post("/api/control", { action: "clear" }); batchNext(); await poll(); location.hash = "#batch"; }
          catch (err) { b.disabled = false; if (err.auth) pairSheet(); else toast(err.message); }
        } }, svg(ICON.next), nextR ? T("Recette suivante") : T("Terminer le batch"))
          : h("button", { class: "btn primary big", onclick: control("clear") }, svg(ICON.check), T("Terminer")));
    } else {
      addTo(box, h("div", { class: "what" }, run.message || T("Cuisson arrêtée")), h("button", { class: "btn ghost", onclick: control("clear") }, T("Fermer")));
    }
    return [head, timeline,
      hasOrig ? h("button", { class: "btn ghost", style: "margin-bottom:10px", onclick: () => { S.showOrigCook = !S.showOrigCook; S.cookKey = null; render(); } }, svg(ICON.globe), orig ? T("Traduire la recette") : T("Voir en français")) : null,
      box,
      h("button", { class: "btn ghost", onclick: helpSheet }, T("Un problème ? (trop liquide, ça accroche…)")),
      run.nextStop && ph === "cooking" ? h("div", { class: "upnext" }, h("span", { class: "eyebrow" }, T("Prochain arrêt")), h("p", null, runNextStopText), h("span", { class: "muted small num", "data-v": "next" }, T("dans {0}", clock(run.nextStop.inMs)))) : null,
      devBox(), bar, bar ? h("div", { class: "cta-space" }) : null];
  }

  // ------------------------------------------------------------------ simulateur (seulement sur le PC de développement)
  function devBox() {
    if (!S.info || !S.info.simulator || !(S.robot && S.robot.run)) return null;
    const sim = (action, extra) => async () => { try { await api.post("/api/sim", Object.assign({ action }, extra || {})); await poll(); } catch (e) { toast(e.message); } };
    const m = (S.robot && S.robot.machine) || {};
    return h("details", { class: "devbox", open: !!(S.robot && S.robot.run) },
      h("summary", { class: "eyebrow" }, T("Simulateur · robot virtuel sur le PC")),
      h("div", { class: "grid3" },
        h("button", { class: "btn ghost", onclick: sim(m.lidOpen ? "close" : "open") }, T(m.lidOpen ? "Fermer couvercle" : "Ouvrir couvercle")),
        h("button", { class: "btn ghost", onclick: sim("pour", { grams: 100 }) }, T("Verser 100 g")),
        h("button", { class: "btn ghost", onclick: sim("pourAll") }, T("Verser tout"))),
      h("div", { class: "grid3" }, [1, 10, 60].map((x) => h("button", { class: "btn " + (S.info.speedup === x ? "primary" : "ghost"), onclick: async () => { await sim("speed", { x })(); S.info.speedup = x; render(); } }, T("Vitesse ×{0}", x)))));
  }

  // ------------------------------------------------------------------ routeur
  let renderToken = 0;
  const route = () => { const [name, arg] = (location.hash || "#accueil").slice(1).split("/"); return { name, arg }; };
  // garder l'écran allumé pendant le pas à pas et la cuisson : on a les mains sales, on ne veut pas le déverrouiller.
  // Refus silencieux (navigateur trop ancien, batterie faible) ; le verrou tombe tout seul quand l'appli passe en arrière-plan.
  let wake = null, wantWake = false;
  async function keepAwake(on) {
    wantWake = on;
    try {
      if (on && !wake && "wakeLock" in navigator && document.visibilityState === "visible") {
        wake = await navigator.wakeLock.request("screen");
        wake.addEventListener("release", () => { wake = null; });
      } else if (!on && wake) { await wake.release(); wake = null; }
    } catch (_) { wake = null; }
  }
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible" && wantWake) keepAwake(true); });

  async function render() {
    const my = ++renderToken;
    const hash = location.hash || "#accueil";
    const { name, arg } = route();
    const tabOf = { recette: "recettes", guide: "recettes", envie: "accueil", frigo: "accueil", profil: "accueil", manuel: "cuisson", nettoyage: "cuisson", journal: "accueil", filtres: "recettes", batch: "semaine", prep: "semaine", historique: "cuisson" };
    if (name === "semaine") document.body.dataset.page = "semaine";
    document.querySelectorAll(".tabs a").forEach((a) => a.classList.toggle("on", a.dataset.tab === (tabOf[name] || name)));
    document.body.dataset.page = name;
    let nodes;
    view.setAttribute("aria-busy", "true");
    try {
      if (name === "recettes") nodes = pageRecipes();
      else if (name === "recette" && arg) nodes = await pageRecipe(decodeURIComponent(arg));
      else if (name === "cuisson") nodes = pageCook();
      else if (name === "guide" && arg) nodes = await pageGuide(decodeURIComponent(arg), Number(hash.split("/")[2] || 0));
      else if (name === "envie") nodes = pageEnvie();
      else if (name === "semaine") nodes = await pageWeek();
      else if (name === "frigo") nodes = pageFridge();
      else if (name === "reglages") nodes = pageSettings();
      else if (name === "creer") nodes = pageCreate();
      else if (name === "profil") nodes = pageProfile();
      else if (name === "nettoyage") nodes = pageCleaning();
      else if (name === "journal") nodes = await pageJournal();
      else if (name === "manuel") nodes = pageManualSet();
      else if (name === "filtres") nodes = pageFilters();
      else if (name === "prep") nodes = await pagePrep();
      else if (name === "batch") nodes = await pageBatch();
      else if (name === "historique") nodes = await pageHistory();
      else if (name === "stats") nodes = await pageStats();
      else nodes = pageHome();
    } catch (e) {
      nodes = [h("div", { class: "empty" }, h("b", null, T("Impossible d'afficher la page")), h("span", null, e.message), h("button", { class: "btn ghost", onclick: render }, T("Réessayer")))];
    }
    if (my !== renderToken) return;
    view.removeAttribute("aria-busy");
    keepAwake(name === "guide" || (name === "cuisson" && !!(S.robot && S.robot.run)));
    const y = window.scrollY, ae = document.activeElement, focusId = ae && ae.id, selStart = ae && ae.selectionStart;
    fillEl(view, nodes);
    Guide.observe(view);
    if (render.sameRoute === hash) { window.scrollTo(0, y); if (focusId) { const f = document.getElementById(focusId); if (f) { f.focus({ preventScroll: true }); try { f.setSelectionRange(selStart, selStart); } catch (_) {} } } }
    else window.scrollTo(0, 0);
    render.sameRoute = hash;
  }
  window.addEventListener("hashchange", () => {
    S.navCount = (S.navCount || 0) + 1;
    render.sameRoute = null;
    S.cookKey = null;
    const rt = route();
    const rid = (rt.name === "recette" || rt.name === "guide") ? rt.id : null;
    if (!rid || rid !== S.origId) S.showOrig = false;
    S.origId = rid;
    closeSheet();
    render();
  });

  // ------------------------------------------------------------------ suivi du robot en direct
  function liveValues(m) {
    return { temp: m.tempC + "°", speed: m.speed ? (m.reverse ? "↺ " : "") + m.speed : "—",
      weight: dec((m.weightG / 1000).toFixed(m.weightG < 10000 ? 2 : 1)) + " kg" };
  }
  // la page Cuisson n'est reconstruite que si sa structure change (phase, étape, couvercle…) ;
  // le reste du temps seuls les chiffres bougent : aucun saut, aucun clignotement
  function cookKey() {
    const st = S.robot; if (!S.online || !st) return "off";
    const m = st.machine, r = st.run;
    const okW = r && r.add && r.add.grams ? Math.max(0, m.weightG - r.add.startWeight) >= r.add.grams * 0.95 : null;
    return [m.ready, m.bowl, m.lidOpen, m.message, r && r.phase, r && r.step, r && r.lidCycled, r && r.text, r && r.origText, !!S.showOrigCook, r && !!r.nextStop, okW, r && r.message].join("|");
  }
  function updateCookLive() {
    const st = S.robot; if (!st) return;
    const set = (k, v) => view.querySelectorAll('[data-v="' + k + '"]').forEach((el) => { if (el.textContent !== String(v)) el.textContent = v; });
    const lv = liveValues(st.machine);
    set("temp", lv.temp); set("speed", lv.speed); set("weight", lv.weight);
    set("net", Math.max(0, st.machine.weightG - (st.machine.tareG || 0)));
    const run = st.run; if (!run) return;
    const p = run.phase === "countdown" ? 100 - (run.countdown / 5) * 100 : run.stepMs ? Math.round(100 * (1 - run.remainingMs / run.stepMs)) : 0;
    view.querySelectorAll('[data-v="ring"]').forEach((el) => el.style.setProperty("--p", p));
    set("remain", clock(run.remainingMs)); set("count", run.countdown);
    if (run.nextStop) set("next", T("dans {0}", clock(run.nextStop.inMs)));
    if (run.add && run.add.grams) {
      const got = Math.max(0, st.machine.weightG - run.add.startWeight);
      set("got", got);
      view.querySelectorAll('[data-v="bar"] i').forEach((el) => (el.style.width = Math.min(100, Math.round(100 * got / run.add.grams)) + "%"));
      // balance : poids atteint → un bip, une vibration et la barre passe au vert (une seule fois par ajout)
      const reached = got >= run.add.grams * 0.95, over = got > run.add.grams * 1.15 + 5, key = run.startedAt + ":" + run.step;
      view.querySelectorAll('[data-v="bar"]').forEach((el) => { el.classList.toggle("ok", reached && !over); el.classList.toggle("over", over); });
      if (reached && S.weighDone !== key) {
        S.weighDone = key; beep(1); try { navigator.vibrate && navigator.vibrate(120); } catch (_) {}
      }
      if (over) set("weighmsg", T("Trop : {0} g de plus que prévu (retire l'excédent si tu peux)", Math.round(got - run.add.grams)));
      else if (reached) set("weighmsg", T("C'est le bon poids : referme le couvercle"));
      else {
        const left = Math.max(0, Math.round(run.add.grams - got));
        set("weighmsg", got > 0 ? T("Encore {0} g", left) : T("Verse directement dans le bol posé sur le robot"));
      }
    }
  }
  function onState(st) {
    S.robot = st; S.online = !!st;
    // un autre téléphone a changé la semaine, la liste ou les réglages : on recharge
    if (st && st.rev && st.rev !== S.rev) { const first = !S.rev; S.rev = st.rev;
      if (!first) loadShared().then(() => { if (["semaine", "reglages"].includes(route().name) && sheet.hidden && !(document.activeElement && /INPUT|TEXTAREA/.test(document.activeElement.tagName))) render(); }); }
    const run = st ? st.run : null;
    const phase = run ? run.phase + ":" + run.step : null;
    const alertPhase = run && ["add", "hand", "done"].includes(run.phase);
    if (phase !== S.lastPhase) {
      if (alertPhase) { beep(3); document.title = T("● À toi · Bae Cuisine"); toast(run.phase === "done" ? T("C'est prêt") : T("À toi : {0}", Guide.plain(run.text))); say(run.phase === "done" ? T("C'est prêt") : T("À toi : {0}", Guide.plain(run.text))); }
      else if (run && run.phase === "countdown") beep(1);
      else document.title = "Bae Cuisine";
      S.lastPhase = phase;
    }
    const typing = document.activeElement && document.activeElement.tagName === "INPUT";
    if (route().name === "cuisson") {
      const k = cookKey();
      if (k !== S.cookKey && !typing && sheet.hidden) { S.cookKey = k; render(); } else updateCookLive();
    }
    refreshLive();
    const badge = $("#cook-badge");
    badge.hidden = !run; badge.classList.toggle("alert", !!alertPhase);
  }
  async function poll() {
    if (document.hidden) return;   // onglet caché : pas d'interrogation chaque seconde pour rien
    let st = null;
    try { st = await api.get("/api/state"); } catch (e) { st = null; }
    onState(st);
  }
  // flux SSE : le robot pousse son état dès qu'il change ; repli sur l'interrogation chaque seconde s'il coupe
  const live = { connected: false, es: null, timer: null, retry: null, delay: 2000 };
  function connectLive() {
    if (!("EventSource" in window)) return startPolling();
    clearTimeout(live.retry); live.retry = null;
    // jeton en paramètre : EventSource n'envoie pas d'en-tête ; un flux appairé n'est jamais chassé par un inconnu
    const es = new EventSource(api.base + "/api/events" + (api.token ? "?t=" + encodeURIComponent(api.token) : "")); live.es = es;
    es.onopen = () => { live.connected = true; live.delay = 2000; stopPolling(); };
    es.onmessage = (e) => { try { onState(JSON.parse(e.data)); } catch (_) {} };
    es.onerror = () => {
      live.connected = false; startPolling();
      // refus (503…) : le navigateur abandonne pour de bon ; on retente nous-mêmes, de plus en plus espacé
      if (es.readyState === EventSource.CLOSED && !live.retry) {
        live.retry = setTimeout(connectLive, live.delay);
        live.delay = Math.min(live.delay * 2, 60000);
      }
    };
  }
  function startPolling() { if (!live.timer) live.timer = setInterval(poll, 1000); }
  function stopPolling() { clearInterval(live.timer); live.timer = null; }
  document.addEventListener("visibilitychange", () => { if (!document.hidden) poll(); });

  async function boot() {
    // 1) affichage immédiat depuis la liste gardée sur le téléphone
    if (cachedRecipes()) render();
    connectLive();
    drawTimers();
    await loadShared();
    loadNotes().then(() => { if (route().name === "accueil" || !location.hash) render(); });
    // 2) mise à jour depuis le robot
    try {
      S.info = await api.get("/api/info");
      if (S.info && S.info.lang && window.I18n) window.I18n.setServerLang(S.info.lang);
      const had = S.recipes.length;
      await loadRecipes();
      await poll();
      if (!had || route().name !== "recette") render();
    } catch (e) { S.online = false; render(); }
  }
  boot();
})();
