// Batch cooking : plusieurs recettes cuisinées à la suite, pour la semaine.
// Logique pure (pas d'affichage) : choix des recettes qui se gardent, ordre qui évite de laver le bol,
// consigne entre deux recettes, conservation et date limite de chaque plat.
(function () {
  "use strict";
  const norm = (s) => (s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/œ/g, "oe");
  const ingText = (r) => norm((r.ingredients || []).flatMap((g) => g.items.map((i) => i.name)).join(" ") + " " + r.title);

  // plats qui ne se préparent pas à l'avance (texture perdue ou risque sanitaire)
  const NOT_AHEAD = /\b(frites?|salade verte|tartare|carpaccio|ceviche|smoothie|milk ?shake|omelette|souffle|cocktail|mojito|granite|chantilly|oeufs? (mollets?|poches?|brouilles?)|tempura|beignets?)\b/;
  const KEEP_PLATS = /^(Plats|Soupes|Sauces et bases|Desserts|Gâteaux|Pains|Accompagnements|Tartes et cakes salés|Petit-déjeuner|Confiseries|Entrées)$/;
  const ODOR = /\b(ail|oignons?|echalotes?|poireaux?|curry|cumin|piment|harissa|gingembre|citronnelle|lardons?|bacon|chorizo|anchois|munster|maroilles|roquefort)\b/;
  const FISH = /\b(poisson|saumon|thon|cabillaud|colin|merlu|lieu|sardines?|maquereaux?|truite|dorade|crevettes?|moules?|calamars?|seiche|crabe|fruits de mer|surimi|petoncles?|coquillages?|crustaces?|saint-jacques|st-jacques|saint jacques|gambas|langoustines?|homard|ecrevisses?|huitres?|palourdes?|poulpes?|encornets?|lottes?|rougets?|harengs?|haddock|eglefin|fletan|turbot|tilapia|pangasius|soles?|raies?|perches?|limande|espadon|bulots?|praires?|anguille|chipirons?|tourteau)\b/;
  const MEAT = /\b(viande|boeuf|veau|porc|agneau|poulet|dinde|canard|lapin|saucisses?|jambon|lardons?|chorizo|merguez|steak|hache)\b/;
  const RICE = /\b(riz|risotto|paella|biryani|pilaf|arroz)\b/;
  const CREAM = /\b(creme anglaise|creme patissiere|mousse|tiramisu|panna cotta|flan|creme brulee|ile flottante|mayonnaise|aioli)\b/;
  const DOUGH = /\b(pate a pizza|pate brisee|pate sablee|pate feuilletee|pate a pain|pate a crepes?|pate a gaufres?)\b/;
  const DRY_ONLY = /\b(chapelure|sucre glace|sucre vanille|poudre|epices? moulues?|gomasio|praline|concassees?)\b/;

  const heatStep = (s) => !!s.machine && (s.machine.tempC > 0 || s.machine.program === "rissoler" || s.machine.program === "vapeur");
  const LIQUID = /\b(eau|lait|creme|huile|bouillon|jus|vin|sauce)\b/;

  /** Ce qu'il faut savoir d'une recette pour l'ordre et la conservation. */
  function profile(r) {
    const t = ingText(r), tt = norm(r.title), steps = r.steps || [];
    const robotSec = steps.reduce((a, s) => a + (s.machine ? s.machine.seconds || 0 : 0), 0);
    const firstMachine = steps.find((s) => s.machine);
    const sweet = r.theme === "Sucré";
    const hot = steps.some(heatStep);
    const dry = !hot && !LIQUID.test(t) && (DRY_ONLY.test(tt) || steps.filter((s) => s.machine).every((s) => (s.machine.seconds || 0) <= 60));
    const fish = FISH.test(t), meat = MEAT.test(t), odor = ODOR.test(t) || fish;
    const coldStart = !!(firstMachine && !heatStep(firstMachine) && (firstMachine.machine.speed || 0) >= 4);
    // temps hors robot (four, repos, poêle…) : la recette avance pendant que le robot fait la suivante
    const robotMin = Math.max(1, Math.round(robotSec / 60));
    const offMin = Math.max(0, (r.totalMinutes || r.minutes || 0) - robotMin - (r.prepMinutes || 0));
    return { sweet, hot, dry, fish, meat, odor, coldStart, robotMin, offMin, stops: r.stops || 0, keep: keepOf(r, tt, t, sweet, fish, meat) };
  }

  const T = (k, ...a) => (window.I18n ? window.I18n.t(k, ...a) : k);
  /** Conservation : plat refroidi en moins de 2 h, en boîte fermée, réfrigérateur à 4 °C (fridge/freezer en jours/mois). */
  function keepOf(r, tt, t, sweet, fish, meat) {
    if (fish) return { fridge: 2, freezer: 2, note: T("poisson : 2 jours maximum au frais") };
    if (RICE.test(tt) || (RICE.test(t) && r.plat === "Plats")) return { fridge: 1, freezer: 1, note: T("riz : refroidir en moins d'1 h, à manger le lendemain") };
    if (CREAM.test(tt)) return { fridge: 2, freezer: 0, note: T("à base d'œufs ou de crème : ne se congèle pas") };
    if (DOUGH.test(tt)) return { fridge: 2, freezer: 2, note: T("pâte filmée au contact") };
    if (r.plat === "Sauces et bases") return { fridge: 4, freezer: 3, note: T("en bocal fermé, ou en portions au congélateur") };
    if (r.plat === "Soupes") return { fridge: 3, freezer: 3, note: T("se congèle très bien en portions") };
    if (r.plat === "Pains") return { fridge: 0, freezer: 2, note: T("2 jours à température ambiante, sinon congeler en tranches") };
    if (sweet) return { fridge: 3, freezer: 2, note: "" };
    if (meat) return { fridge: 3, freezer: 3, note: "" };
    return { fridge: 3, freezer: 3, note: "" };
  }

  // groupe d'ordre : ce qui salit le moins d'abord, l'odorant et le poisson en dernier
  const group = (p) => p.dry && !p.hot && !p.odor && !p.meat ? 0 : p.sweet ? 1 : !p.odor && !p.meat ? 2 : !p.fish ? 3 : 4;

  /** Ordre : groupe, puis le plus de temps hors robot d'abord (le four tourne pendant la recette suivante). */
  function order(fulls) {
    const loc = window.I18n ? window.I18n.locale() : "fr-FR";
    return fulls.map((r) => ({ r, p: profile(r) }))
      .sort((a, b) => group(a.p) - group(b.p) || b.p.offMin - a.p.offMin || a.r.title.localeCompare(b.r.title, loc));
  }

  /** Que faire du bol entre deux recettes. level : 0 essuyer, 1 rincer, 2 laver. */
  function between(a, b, nextTitle) {
    if ((a.fish && !b.fish) || (a.odor && !b.odor) || (a.meat && b.sweet))
      return { level: 2, text: T("Lave le bol, la lame et le couvercle à l'eau chaude savonneuse (ou programme Nettoyage), sinon le goût passe dans « {0} ».", nextTitle) };
    if (a.hot && b.coldStart) return { level: 1, text: T("Rince le bol à l'eau froide : il doit être froid pour hacher sans chauffer.") };
    if (a.dry && !a.hot) return { level: 0, text: T("Un coup d'essuie-tout dans le bol suffit.") };
    if (a.sweet && !b.sweet) return { level: 1, text: T("Rince le bol et la lame à l'eau chaude.") };
    return { level: 1, text: T("Rince rapidement le bol à l'eau chaude.") };
  }

  /** Plan complet : ordre, consigne avant chaque recette, durées. */
  function plan(fulls) {
    const items = order(fulls);
    items.forEach((it, i) => { it.before = i ? between(items[i - 1].p, it.p, it.r.title) : null; });
    const robotMin = items.reduce((a, it) => a + it.p.robotMin + it.p.stops, 0) + Math.max(0, items.length - 1) * 4;
    const handMin = items.reduce((a, it) => a + (it.r.prepMinutes || 0), 0);
    const washes = items.filter((it) => it.before && it.before.level === 2).length;
    return { items, robotMin, handMin, washes };
  }

  /** Date limite lisible (« mer. 26 ») à partir d'aujourd'hui. */
  function until(days, from) {
    const d = new Date(from || Date.now()); d.setDate(d.getDate() + days);
    return d.toLocaleDateString(window.I18n ? window.I18n.locale() : "fr-FR", { weekday: "short", day: "numeric" });
  }

  /** Recette qui se prête au batch cooking : se garde, pas trop longue, pas trop d'arrêts. */
  function suitable(r) {
    return KEEP_PLATS.test(r.plat || "") && !NOT_AHEAD.test(norm(r.title)) && r.minutes >= 10 && r.minutes <= 150 && (r.stops || 0) <= 5
      && !/^(nettoyage|rincage|prelavage|detartrage)/.test(norm(r.title));
  }

  /** Proposition : une soupe, deux plats, une base, un dessert. */
  function suggest(recipes, rand) {
    rand = rand || Math.random;
    const pool = recipes.filter(suitable);
    const score = (r) => (r.favorite ? 3 : 0) + (r.image ? 1 : 0) + rand() * 3;
    const out = [];
    for (const test of [(r) => r.plat === "Soupes", (r) => r.plat === "Plats", (r) => r.plat === "Plats", (r) => r.plat === "Sauces et bases", (r) => /Desserts|Gâteaux/.test(r.plat)]) {
      const c = pool.filter((r) => test(r) && !out.includes(r)).map((r) => [score(r), r]).sort((a, b) => b[0] - a[0]);
      if (c.length) out.push(c[0][1]);
    }
    return out;
  }

  window.Batch = { profile, order, between, plan, until, suitable, suggest };
})();
