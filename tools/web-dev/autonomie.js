/*
 * Cuisson autonome et classement des recettes — version de référence en JavaScript.
 * Utilisée par le robot simulé ; la même logique sera portée en Kotlin dans core/ (avec tests).
 *
 * Principe : le robot enchaîne seul les réglages machine. Il ne s'arrête que pour un « ajout »
 * (ingrédient à mettre, accessoire à changer) ou une action « à toi » (sortir le panier, four…).
 * Il reprend seul quand le poids attendu est atteint et le couvercle refermé, après un décompte de 5 s.
 */
"use strict";

const norm = (s) => (s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/œ/g, "oe").replace(/æ/g, "ae");

// ------------------------------------------------------------------ classement thème › cuisine › plat

const SWEET = /\b(gateau|dessert|creme (anglaise|patissiere|brulee|dessert)|mousse au chocolat|cookie|biscuit|brownie|muffin|cake|tarte (aux|au) (pomme|poire|fraise|citron|chocolat)|confiture|compote|sorbet|glace|caramel|chocolat|pancake|crepe|gaufre|brioche|sucre glace|smoothie|milkshake|flan|tiramisu|panna cotta|macaron|madeleine|financier|riz au lait|pate a tartiner|cheesecake|clafoutis|crumble|meringue|chantilly|praline|nougat|fondant|beignet|truffes? (energetiques?|au chocolat|coco)|energy balls?|boules? energetiques?|boulettes? energetiques?|porridge|granola|overnight oats)/;
const CUISINES = [
  ["Arabe", /\b(tajine|couscous|chorba|harira|chakchouka|shakshuka|merguez|ras el hanout|zaatar|houmous|hummus|falafels?|taboule|baba ganoush|kefta|pastilla|bastilla|msemen|harissa|mechoui|loubia|briouates?|briouat|rfissa|seffa|chebakia|makroud|mhencha|zaalouk|batbout|harcha|baghrir|mechouia|lablabi|bsissa|tchektchouka|maakouda|bourek|libanais\w*|marocain\w*|tunisien\w*|algerien\w*|oriental\w*)\b/],
  ["Oriental", /\b(mhalbi|baklava|makrout|corne de gazelle|kalb el louz|basboussa|griwech|loukoum)\b/],
  ["Grec", /\b(tzatziki|moussaka|souvlaki|gyros|pita|tarama|spanakopita|tsatsiki|dolmades|horiatiki|keftedes|avgolemono|loukoumades|pastitsio|grec\w*)\b/],
  ["Chinois", /\b(cantonais|aigre[- ]doux|wok|dim sum|bao|chow mein|pekin\w*|sichuan|szechuan|cinq[- ]epices|riz frit|canard laque|hoisin|chinois\w*|won ?tons?|chop suey|dumplings)\b/],
  ["Vietnamien", /\b(pho|bo bun|banh|nems?|porc au caramel|rouleaux de printemps|vietnamien\w*)\b/],
  ["Thaï", /\b(thai\w*|curry (vert|rouge|jaune)|tom (yam|kha)|pad thai|satay|citronnelle|massaman|panang|som tam)\b/],
  ["Japonais", /\b(sushi|maki|ramen|miso|teriyaki|tempura|gyoza|yakitori|udon|matcha|wasabi|onigiri|japonais\w*|mochis?|yakisoba|okonomiyaki|katsu|donburi|tonkatsu|dorayaki|japon\w*)\b/],
  ["Indien", /\b(dahl|dal|tikka|masala|biryani|naan|tandoori|korma|chutney|samoussas?|samosas?|butter chicken|garam|paneer|lassi|raita|indien\w*|chana|aloo|pakoras?|bhajis?|vindaloo|madras|chapatis?|kheer|kulfi)\b/],
  ["Italien", /\b(risotto|pesto|bolognaise|lasagnes?|pizzas?|tiramisu|panna cotta|carbonara|gnocchis?|polenta|minestrone|focaccia|ciabatta|parmigiana|osso buco|arrabbiata|cannellonis?|raviolis?|tagliatelles?|spaghettis?|pennes?|italien\w*|arancinis?|bruschettas?|rigatonis?|fettuccines?|linguines?|orecchiette|farfalles?|tortellinis?|crostinis?|cantucci|amaretti|semifreddo|saltimbocca|vitello|caponata|piccata|calzone|stracciatella|zabaglione|biscotti|ossobuco|antipasti|risi (e )?bisi|puttanesca|amatriciana|burrata|panettone|pandoro|grissinis?|caprese|frittata|limoncello|toscan\w*|sicilien\w*|napolitain\w*|milanais\w*|bolzano|gorgonzola)\b/],
  ["Espagnol", /\b(gaspacho|gazpacho|paella|tortilla espagnole|churros|patatas|salmorejo|crema catalana|espagnol\w*|tapas|albondigas|pimientos|padron|membrillo|turron|sangria|pisto|fabada|catalan\w*|andalou\w*)\b/],
  ["Mexicain", /\b(chili|tacos?|burritos?|guacamole|fajitas?|quesadillas?|enchiladas?|nachos|tex[- ]mex|mexicain\w*|pozole|elote|tostadas|chilaquiles|horchata)\b/],
  ["Allemand", /\b(spaetzle|spatzle|bretzels?|strudel|schnitzel|bratwurst|stollen|kasekuchen|allemand\w*|streusel|kassler|kn\w?odel\w*|spaetzles|spatzles?|bratkartoffeln|sauerbraten|currywurst|leberkase|apfelstrudel|lebkuchen|zwiebelkuchen|berliner|pumpernickel|foret[- ]noire|kaiserschmarrn|sachertorte|linzer|bienenstich|franzbrotchen|quark)\b/],
  ["Africain", /\b(mafe|yassa|thieboudienne|poulet dg|ndole|attieke|alloco|bissap|africain\w*|moambe|thiakry|senegalais\w*|ivoirien\w*|camerounais\w*)\b/],
  ["Libanais", /\b(fattouche|fatayer|manakish|man.ouche|kebbe|kibbeh|labneh|moutabal|mouhammara|shawarma|chawarma)\b/],
  ["Turc", /\b(pide|lahmacun|borek|kofte|kebab|doner|simit|imam bayildi|menemen|ayran|turc\w*|turque)\b/],
  ["Portugais", /\b(pasteis|pastel de nata|nata|bacalhau|caldo verde|bifana|piri[- ]piri|francesinha|portugais\w*)\b/],
  ["Brésilien", /\b(moqueca|feijoada|brigadeiros?|pao de queijo|acai|coxinhas?|bresilien\w*)\b/],
  ["Britannique", /\b(scones?|shortbread|trifle|fish and chips|shepherd.?s pie|cottage pie|banoffee|lemon curd|crumpets|irish|anglais|ecossais\w*|irlandais\w*|christmas pudding|mince pie|sticky toffee|bread pudding)\b/],
  ["Suisse", /\b(rostis?|zurichoise|zurich\w*|bircher\w*)\b/],
  ["Néerlandais", /\b(stamppot|poffertjes|hutspot|bitterballen|stroopwafels?|neerlandais\w*)\b/],
  ["Belge", /\b(waterzooi|carbonade|chicons|belges?)\b/],
  ["Polonais", /\b(pierogis?|ruskie|bigos|zurek|golabki|kielbasa|paczki|sernik|polonais\w*)\b/],
  ["Hongrois", /\b(goulash|goulasch|gulasch|gulyas|paprikash|langos|lecso|hongrois\w*)\b/],
  ["Russe", /\b(borscht|bortsch|pelmenis?|stroganoff|syrniki|koulibiac|russe)\b/],
  ["Scandinave", /\b(smorrebrod|gravlax|kanelbullar|kottbullar|danish|suedois\w*|danois\w*|norvegien\w*|finlandais\w*|scandinave\w*)\b/],
  ["Indonésien", /\b(gado[- ]gado|nasi goreng|mie goreng|rendang|sambal|bami|indonesien\w*|balinais\w*)\b/],
  ["Coréen", /\b(kimchi|bibimbap|bulgogi|tteok\w*|gochujang|coreen\w*)\b/],
  ["Antillais", /\b(colombo|accras|blaff|creole\w*|antillais\w*|planteur|ti[- ]punch)\b/],
  ["Américain", /\b(burgers?|pancakes?|cookies?|brownies?|cheesecake|muffins?|bagels?|coleslaw|barbecue|bbq|milkshakes?|hot[- ]dogs?|mac and cheese|carrot cake|americain\w*|cupcakes?|donuts?|jambalaya|gumbo|cornbread|pulled pork|cobbler|key lime|club sandwich|cesar|caesar|banana bread|pecan|whoopie|chicken wings|spare ?ribs|new york|cajun)\b/],
  ["Asiatique", /\b(asiatique|teriyaki|the vert|nouilles (asiatiques|chinoises|de riz|soba|udon))\b/],
];
// ingrédients assez typiques pour classer une recette quand le titre ne dit rien
const STRONG_INGREDIENTS = [
  ["Arabe", /\b(ras el hanout|harissa|citron confit|zaatar|tahini|merguez|semoule de couscous)\b/],
  ["Indien", /\b(garam masala|tandoori|paneer|ghee)\b/],
  ["Thaï", /\b(citronnelle|pate de curry (vert|rouge|jaune)|galanga|kaffir)\b/],
  ["Japonais", /\b(miso|mirin|wasabi|nori)\b/],
  ["Chinois", /\b(sauce hoisin|sauce d'huitre|cinq[- ]epices)\b/],
  ["Mexicain", /\b(jalapenos?|tortillas? de mais)\b/],
];
const PLAT_RULES = [
  ["Soupes", /\b(soupe|veloute|potage|bouillon|chorba|harira|gaspacho|minestrone|pho|tom (yam|kha))\b/],
  ["Sauces et bases", /\b(sauce|bechamel|mayonnaise|pesto|vinaigrette|pate (brisee|feuilletee|sablee|a pizza)|fond de|coulis|ketchup)\b/],
  ["Entrées", /\b(entree|salade|taboule|verrine|terrine|tartare|carpaccio)\b/],
  ["Apéritif", /\b(houmous|hummus|tapenade|dip|guacamole|aperitif|tartinade)\b/],
  ["Accompagnements", /\b(puree|riz|semoule|gratin|legumes|frites|polenta|boulgour|quinoa)\b/],
  ["Pains", /\b(pain|baguette|focaccia|naan|brioche|petits pains|bagel)\b/],
  ["Boissons", /\b(smoothie|jus|milkshake|limonade|cocktail|the glace|lassi|boisson)\b/],
  ["Gâteaux", /\b(gateau|cake|cheesecake|fondant|brownie|muffin|quatre[- ]quarts|bundt)\b/],
  ["Biscuits", /\b(cookie|biscuit|sable|macaron|madeleine|financier|tuile)\b/],
  ["Petit-déjeuner", /\b(pancake|crepe|gaufre|porridge|granola|petit[- ]dejeuner)\b/],
  ["Confiseries", /\b(confiture|pate a tartiner|caramel|nougat|praline|truffe)\b/],
  ["Bébé", /\b(bebe|petit pot)\b/],
];

const SALTY_TITLE = /\b(poulet|boeuf|veau|porc|agneau|canard|dinde|jambon|lardons?|lard|saucisses?|chorizo|saumon|thon|cabillaud|poisson|crevettes?|gambas|moules|fromage(?! blanc)|chevre|feta|roquefort|parmesan|mozzarella|legumes?|soupe|veloute|potage|gratin|quiche|pizza|sauce|oignons?|epinards|champignons?|courgettes?|tomates?|salade|tapenade|flambee|brocolis?|poireaux?|pommes de terre|asperges|aubergines?|poivrons?|herbes|ail|oeufs?|duchesse|saucisson|farcis?|schupfnudeln|pide|graines|cereales)\b/;
const SALTY_ING = /\b(oignons?|ail|echalotes?|poivre|bouillon|lardons?|jambon|parmesan|gruyere|emmental|moutarde|viande|poulet|boeuf|porc|saumon|thon|sel de celeri|herbes de provence|persil|ciboulette|basilic|thym)\b/g;
const SWEET_ING = /\b(sucre|sucre glace|sucre vanille|sucre roux|cassonade|chocolat|miel|confiture|vanille|cannelle|sirop|caramel|fraises?|framboises?|pommes?|poires?|bananes?|mangues?|abricots?|cerises?|myrtilles?|citron|amandes en poudre|creme fouettee|mascarpone|lait concentre)\b/g;

function sweetOrSalty(r) {
  const t = norm(r.title);
  const ingr = norm((r.ingredients || []).flatMap((g) => g.items.map((i) => i.name)).join(" ; "));
  let sweet = (SWEET.test(t) ? 4 : 0) + Math.min(4, (ingr.match(SWEET_ING) || []).length);
  let salty = (SALTY_TITLE.test(t) ? 4 : 0) + Math.min(4, (ingr.match(SALTY_ING) || []).length);
  if (/\b(boissons?|smoothie|jus|milkshake)\b/.test(t)) sweet += 2;
  // pain ordinaire : salé, sauf pain sucré (brioche, chocolat, épices, fruits…)
  if (/\b(poulet|boeuf|veau|porc|agneau|canard|dinde|jambon|lardons?|saucisses?|saucisson|chorizo|saumon|thon|cabillaud|poisson|crevettes?|gambas|magret)\b/.test(t)) return "Salé";
  if (/\b(pains?|baguettes?|miche|fougasse)\b/.test(t) && !/(chocolat|epice|perdu|raisin|miel|pomme(?! de terre)|myrtille|fruit|brioche|lait|sucre|cannelle|pudding|coing|banane)/.test(t)) return "Salé";
  return sweet > salty ? "Sucré" : "Salé";
}

function classify(r) {
  const tags = r.tags || [];
  const tag = (k) => { const t = tags.find((x) => x.startsWith(k + ":")); return t ? t.slice(k.length + 1) : null; };
  const hay = norm(r.title + " " + (r.category || "") + " " + tags.join(" "));
  const theme = tag("theme") || sweetOrSalty(r);
  // programmes d'entretien du robot (prélavage, nettoyage, détartrage) : pas des repas
  if (/(prelavage|nettoyage|detartrage|lavage du bol)/.test(norm(r.title))) return { theme, cuisine: tag("cuisine") || "Français", plat: "Entretien" };
  let cuisine = tag("cuisine");
  if (!cuisine) {
    const ingr = norm((r.ingredients || []).flatMap((g) => g.items.map((i) => i.name)).join(" "));
    const titleN = norm(r.title);
    const hit = CUISINES.find(([, re]) => re.test(titleN)) || STRONG_INGREDIENTS.find(([, re]) => re.test(ingr));
    cuisine = hit ? hit[0] : "Français";
    if (theme === "Sucré" && cuisine === "Arabe") cuisine = "Oriental";
  }
  let plat = tag("plat");
  if (!plat) {
    const hit = PLAT_RULES.find(([, re]) => re.test(hay));
    plat = hit ? hit[0] : theme === "Sucré" ? "Desserts" : "Plats";
    // catégories sucrées sur une recette salée (cake au jambon, tarte aux poireaux…)
    if (theme === "Salé" && ["Gâteaux", "Biscuits", "Confiseries", "Desserts", "Petit-déjeuner"].includes(plat))
      plat = /\b(tarte|cake|muffin|quiche|gateau|crumble|gaufre|crepe|beignet)/.test(norm(r.title)) ? "Tartes et cakes salés" : "Plats";
    if (theme === "Sucré" && ["Plats", "Accompagnements", "Soupes", "Sauces et bases", "Entrées", "Apéritif"].includes(plat)) plat = "Desserts";
  }
  return { theme, cuisine, plat };
}

// ------------------------------------------------------------------ analyse des étapes

const ADD_RE = /\b(ajout\w*|mettre|mets|verser|incorpor\w*|remettre|inserer|disposer|placer|peser|racler|retirer|vider|transvaser|parsemer|etaler|laver|deposer)\b/;
const BEFORE_RE = /^(si necessaire,?\s*)?(pousser|repousser|racler|installer|poser|fermer|couvrir|verifier|gouter|controler|ouvrir)\b|si necessaire|si besoin|sinon|le cas echeant/;
const STOP_WORDS = new Set(["pour", "avec", "dans", "frais", "fraiche", "fraiches", "entier", "entiere", "cuits", "cuites", "moyenne", "gousse", "gousses",
  "feuilles", "feuille", "branche", "pincee", "bouquet", "bouquets", "poignee", "tranches", "tiges", "sachet", "morceaux", "liquide", "froid", "froide",
  "bien", "petit", "petits", "petite", "grosse", "gros", "rouge", "rouges", "vert", "verte", "verts", "blanc", "blanche", "noir", "noire", "concassees",
  "concasse", "seche", "seches", "nature", "fondu", "facultatif", "extrait"]);

function stems(r) {
  const out = new Set();
  for (const g of r.ingredients || []) for (const i of g.items) for (const w of norm(i.name).split(/[^a-z]+/))
    if (w.length >= 4 && !STOP_WORDS.has(w)) out.add(w.replace(/(s|x)$/, ""));
  return [...out];
}

function minutesIn(text) {
  const t = norm(text);
  let m = /(\d+)\s*h\s*(\d+)?/.exec(t);
  if (m && /(laisser|reposer|lever|refrigerer|reserver|four|cuire)/.test(t)) return Number(m[1]) * 60 + Number(m[2] || 0);
  m = /(\d+)\s*(?:a\s*\d+\s*)?min/.exec(t);
  if (m && /(laisser|reposer|lever|refrigerer|reserver|four|cuire|couvrir)/.test(t)) return Number(m[1]);
  return 0;
}

/** Détermine pour chaque étape : "add" (ajout, arrêt), "hand" (action à faire, arrêt), "auto" (enchaînée), "end" (après la dernière étape machine). */
function analyze(r) {
  const steps = r.steps || [];
  const st = stems(r);
  const lastMachine = steps.reduce((acc, s, i) => (s.machine ? i : acc), -1);
  const firstMachine = steps.findIndex((s) => s.machine);
  let content = 22, hotBlend = false;
  const out = steps.map((s, i) => {
    const t = norm(s.text);
    const verb = ADD_RE.test(t);
    const mentions = st.some((w) => t.includes(w));
    let stop;
    if (s.machine && s.machine.program === "turbo") stop = "hand";
    else if (s.machine) {
      const prev = steps[i - 1];
      const loadedBefore = prev && !prev.machine && (prev.weigh || ADD_RE.test(norm(prev.text)));
      if (i === firstMachine && !loadedBefore) stop = "add";
      // geste à faire AVANT que le moteur tourne (poser le batteur, racler, vérifier la cuisson) : arrêt, pas d'enchaînement
      else stop = s.weigh || verb || mentions ? "add" : BEFORE_RE.test(t) ? "hand" : "auto";
    } else if (i > lastMachine) stop = "end";
    else stop = s.weigh || verb ? "add" : "hand";
    let hot = false;
    if (s.machine) {
      const m = s.machine;
      if (((m.program === "manuel" && !m.tempC && m.speed >= 4) || m.program === "petrir") && content >= 60) { hot = true; hotBlend = true; }
      if (m.tempC) content = m.tempC; else if (m.program === "vapeur") content = 100; else if (m.program === "rissoler") content = 130;
    }
    return Object.assign({}, s, { stop, hot, timerMinutes: s.machine ? 0 : minutesIn(s.text) });
  });
  // arrêts « vrais » : ceux qui tombent après le premier réglage machine (le chargement initial est attendu)
  const stopsAfterStart = out.filter((s, i) => i > firstMachine && (s.stop === "add" || s.stop === "hand")).length;
  return { steps: out, hotBlend, stops: stopsAfterStart };
}

function prepare(r) {
  const c = classify(r);
  const a = analyze(r);
  return Object.assign({}, r, c, { steps: a.steps, hotBlend: a.hotBlend, stops: a.stops,
    keywords: (r.ingredients || []).flatMap((g) => g.items.map((i) => i.name)).join(" ") });
}

// Mêmes limites que core/.../machine/Safety.kt (et check() de construire_recettes.py) : une recette dont un réglage
// sort des limites du Connect (recette écrite pour un autre modèle) n'est pas proposée.
const TEMPS = [0, 37, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130];
function safe(r) {
  let hot = 0;
  for (const s of r.steps || []) {
    const m = s.machine;
    // bol vidé et rincé à l'eau froide (ou lavé) : il n'est plus chaud (le robot revérifie la vraie température avant un Turbo)
    if (/rincer [^.]*(à l['’]eau froide|sous l['’]eau froide)|laver le bol|bol (mixeur )?(propre|lavé|nettoyé et refroidi)/i.test(s.text || "")) hot = 0;
    if (!m) continue;
    if (m.program === "turbo") { if (m.accessory === "whisk" || hot >= 60) return false; continue; }
    if (!(m.seconds >= 1)) return false;
    if (m.tempC && !TEMPS.includes(m.tempC)) return false;
    if (m.program === "manuel") {
      if (m.speed < 1 || m.speed > 10) return false;
      if ((m.tempC > 0 || m.reverse) && m.speed > 3) return false;
      if (m.accessory === "whisk" && m.speed > 4) return false;
      if (m.seconds > (m.speed > 6 ? 15 : 99) * 60) return false;
      if (m.tempC > 0) hot = m.tempC;
    } else if (m.program === "petrir") { if (m.seconds > 120) return false; }
    else if (m.program === "rissoler") { if (m.seconds > 840) return false; hot = 130; }
    else if (m.program === "vapeur") { if (m.seconds > 99 * 60) return false; hot = 100; }
  }
  return true;
}

function summary(r, favorite) {
  return {
    id: r.id, title: r.title, theme: r.theme, cuisine: r.cuisine, plat: r.plat, minutes: r.totalMinutes || 0,
    servings: r.servings || 0, difficulty: r.difficulty || 1, source: r.source || "imported", image: !!r.image,
    // liste allégée : pas de « keywords » (= les ingrédients, recalculés sur le téléphone), favori et calories
    // seulement quand ils existent (absents = faux / 0)
    stops: r.stops, favorite: favorite ? true : undefined, tags: (r.tags || []).filter((t) => !t.includes(":")),
    // noms d'ingrédients séparés (mode frigo) et calories par portion (données Lidl quand elles existent)
    ing: (r.ingredients || []).flatMap((g) => g.items.map((i) => i.name)).slice(0, 30),
    kcal: r.nutrition && r.nutrition.kcal > 0 ? r.nutrition.kcal : undefined,
  };
}
function detail(r, favorite) {
  return Object.assign(summary(r, favorite), {
    totalMinutes: r.totalMinutes, prepMinutes: r.prepMinutes, notes: r.notes || "", author: r.author || "",
    ingredients: r.ingredients || [], steps: r.steps, hotBlend: r.hotBlend, imageCredit: r.imageCredit || "", nutrition: r.nutrition || null,
  });
}

// ------------------------------------------------------------------ moteur de cuisson autonome

const COUNTDOWN_MS = 5000;

// Réglages importés vérifiés, retenus par recette (core/.../recipes/ReviewedSettings.kt) : empreinte d'un réglage = tout
// ce qui part au moteur, même forme que ReviewedSettings.print ; l'index de l'étape n'en fait pas partie.
const REVIEW_REFUSAL = "Vérifie les réglages importés de cette recette avant de la lancer.";
function settingPrint(m) {
  return [m.program || "manuel", m.seconds || 0, m.speed || 0, m.tempC || 0, m.reverse ? 1 : 0, m.accessory === "whisk" ? "whisk" : "blade", m.pulses || 0].join("/");
}
// réglages marqués (needsReview) pas encore vérifiés pour cette recette ([verified] : empreintes déjà vérifiées)
function toCheck(r, verified) {
  const done = new Set(verified || []);
  return (r.steps || []).map((s, i) => ({ s, i })).filter((x) => x.s.machine && x.s.needsReview && !done.has(settingPrint(x.s.machine)))
    .map((x) => ({ step: x.i, text: String(x.s.text || "").slice(0, 300), setting: x.s.machine, print: settingPrint(x.s.machine) }));
}

function createEngine({ machine, setMotor, beep }) {
  let run = null;

  const steps = () => run.r.steps;
  const settingOf = (s) => s && s.machine ? s.machine : null;

  function done(i) {
    setMotor(null);
    run.phase = "done";
    run.finish = steps().slice(i).filter((s) => s.stop === "end").map((s) => s.text);
    beep("alert");
  }
  function enter(i, chainedFromCook) {
    run.step = i;
    run.message = "";
    const s = steps()[i];
    if (!s || s.stop === "end") return done(i);
    if (s.stop === "add" || s.stop === "hand") {
      setMotor(null);
      run.phase = s.stop;
      run.add = s.weigh ? { label: s.weigh.label, grams: s.weigh.grams, startWeight: machine.weightG, got: 0 } : null;
      run.sawOpen = machine.lidOpen; run.lidCycled = false; run.held = false; run.lastOpens = machine.lidOpens || 0;
      beep("alert");
      return;
    }
    // étape enchaînée
    if (chainedFromCook) return cook(i);
    countdown(i);
  }
  function countdown(i) {
    setMotor(null);
    run.phase = "countdown"; run.pending = i; run.countdownMs = COUNTDOWN_MS;
    beep("short");
  }
  function cook(i, keepRemaining) {
    const s = steps()[i];
    run.step = i;
    if (machine.lidOpen) { run.phase = "paused"; run.message = "Couvercle ouvert : ferme-le pour continuer."; setMotor(null); return; }
    if (!machine.bowl) { run.phase = "paused"; run.message = "Bol absent."; setMotor(null); return; }
    // Safety.kt juge sur la température RÉELLE du contenu (bol déjà chaud avant la recette, par ex.)
    const m = s.machine, hotNow = machine.tempC >= 60;
    if (m.program === "turbo" && hotNow) { run.phase = "paused"; run.message = "Turbo refusé : contenu à " + Math.round(machine.tempC) + " °C (60 °C maximum)."; setMotor(null); return; }
    if ((s.hot || (hotNow && m.program !== "turbo" && !m.tempC && (m.program === "petrir" || m.speed >= 4))) && !run.hotBlendOk) {
      run.phase = "paused"; run.hotPause = true; run.message = "Contenu chaud : appuie sur Reprendre pour autoriser le mixage (bouchon en place)."; setMotor(null); return;
    }
    run.phase = "cooking"; run.message = "";
    // Turbo : N coups de 1 s séparés de 1 s (Safety.kt : 3 s max par appui), jamais N secondes d'affilée
    if (!keepRemaining) { run.stepMs = m.program === "turbo" ? m.seconds * 2000 - 1000 : m.seconds * 1000; run.remaining = run.stepMs; }
    setMotor(s.machine);
  }
  function resolve() {
    const i = run.step, s = steps()[i];
    run.add = null;
    if (s.machine) countdown(i);
    else {
      const n = steps()[i + 1];
      if (n && n.machine && n.stop === "auto") countdown(i + 1);
      else enter(i + 1);
    }
  }

  function start(r, opts) {
    if (run && run.phase !== "done" && run.phase !== "stopped") return "Une cuisson est déjà en cours.";
    if (!machine.bowl) return "Bol absent : mets le bol en place.";
    // réglages importés pas encore vérifiés pour cette recette : accord explicite exigé (CookEngine.REVIEW_REFUSAL), sur la
    // liste calculée ici ; ceux confirmés sont retenus (opts.record), le lancement suivant ne redemande rien
    const pending = toCheck(r, opts.verified);
    if (pending.length) {
      const shown = opts.reviewOk === true && Array.isArray(opts.reviewed) ? opts.reviewed : null;
      if (!shown || pending.some((x) => !shown.includes(x.print))) return REVIEW_REFUSAL;
      if (opts.record) opts.record(pending.map((x) => x.print));
    }
    if (r.hotBlend && !opts.hotBlendOk) return "Autorise le mixage chaud pour lancer cette recette.";
    const firstStop = r.steps[0] && r.steps[0].stop;
    if (machine.lidOpen && firstStop === "auto") return "Ferme le couvercle du robot.";
    run = { r, step: 0, phase: "", startedAt: Date.now(), hotBlendOk: !!opts.hotBlendOk, from: opts.from || "robot", remaining: 0, stepMs: 0,
      add: null, sawOpen: false, lidCycled: false, held: false, lastOpens: machine.lidOpens || 0, countdownMs: 0, pending: 0, finish: [], message: "" };
    enter(0);
    return null;
  }

  function control(action, body) {
    if (!run) return "Aucune cuisson en cours.";
    switch (action) {
      case "pause":
        if (run.phase !== "cooking") return "Rien à mettre en pause.";
        setMotor(null); run.phase = "paused"; run.message = "En pause"; return null;
      case "resume":
        if (run.phase !== "paused") return "La cuisson n'est pas en pause.";
        if (machine.lidOpen) return "Ferme le couvercle pour reprendre.";
        if (run.hotPause) { run.hotBlendOk = true; run.hotPause = false; }   // Reprendre = accord explicite (hotBlendConfirmed)
        cook(run.step, run.remaining > 0); return null;
      case "stop":
        setMotor(null); run.phase = "stopped"; run.message = "Cuisson arrêtée"; return null;
      case "added":
        if (run.phase === "timer") { enter(run.step + 1); return null; }
        if (run.phase !== "add" && run.phase !== "hand") return "Le robot n'attend rien pour l'instant.";
        if (steps()[run.step].machine && machine.lidOpen) return "Ferme le couvercle, le robot repart ensuite.";
        resolve(); return null;
      case "wait":
        if (run.phase !== "countdown") return "Pas de reprise en cours.";
        run.step = run.pending; enter(run.pending); run.held = true; return null;
      case "timer":
        if (run.phase !== "hand") return "Pas de minuteur pour cette étape.";
        run.phase = "timer"; run.stepMs = Math.max(1, Number(body.minutes) || 1) * 60000; run.remaining = run.stepMs; return null;
      case "skip":
        // étape facultative (« si nécessaire… », « sinon passer ») : on ne la fait pas, on passe à la suivante
        if (run.phase !== "add" && run.phase !== "hand") return "Rien à passer pour l'instant.";
        run.add = null; enter(run.step + 1); return null;
      case "clear":
        if (run.phase !== "done" && run.phase !== "stopped") return "Arrête d'abord la cuisson.";
        run = null; return null;
      default: return "Action inconnue.";
    }
  }

  function tick(dt, simDt) {
    if (!run) return null;
    // suivi du couvercle : ouvert puis refermé = « j'ai ajouté »
    // machine.lidOpens compte chaque ouverture (même très brève entre deux lectures)
    if ((machine.lidOpens || 0) !== run.lastOpens) { run.sawOpen = true; run.lastOpens = machine.lidOpens || 0; }
    if (machine.lidOpen) run.sawOpen = true;
    if (!machine.lidOpen && run.sawOpen) run.lidCycled = true;

    switch (run.phase) {
      case "cooking":
        if (machine.lidOpen) { setMotor(null); run.phase = "paused"; run.message = "Couvercle ouvert : pause."; break; }
        run.remaining -= simDt;
        { const sm = steps()[run.step].machine; if (sm.program === "turbo" && run.remaining > 0) setMotor(Math.floor((run.stepMs - run.remaining) / 1000) % 2 ? null : sm); }
        if (run.remaining <= 0) {
          const next = steps()[run.step + 1];
          if (next && next.stop === "auto") cook(run.step + 1); else enter(run.step + 1, true);
        }
        break;
      case "timer":
        run.remaining -= simDt;
        if (run.remaining <= 0) { beep("alert"); enter(run.step + 1); }
        break;
      case "add": {
        if (run.held) break;
        const a = run.add, got = a ? machine.weightG - a.startWeight : 0;
        if (a) a.got = Math.max(0, got);   // publié comme CookEngine.Add.got : la page lit cette progression
        // poids stable 1,2 s : un doigt sur l'écran ou le couvercle qu'on ferme font monter la balance (CookEngine.kt)
        if (a && Math.abs(machine.weightG - (a.steadyW === undefined ? Infinity : a.steadyW)) > 5) { a.steadyW = machine.weightG; a.steadyMs = 0; } else if (a) a.steadyMs += simDt;
        const steady = !a || a.steadyMs >= 1200;
        const weightOk = !a || (steady && got >= a.grams * 0.95);
        const machineStep = !!steps()[run.step].machine;
        if (machineStep && weightOk && !machine.lidOpen && (run.lidCycled || (a && run.sawOpen))) resolve();
        else if (!machineStep && a && weightOk && run.sawOpen) resolve();
        break;
      }
      case "countdown":
        if (machine.lidOpen) { enter(run.pending); run.message = "Couvercle ouvert : reprise annulée."; break; }
        run.countdownMs -= dt;
        if (run.countdownMs <= 0) cook(run.pending);
        break;
    }
    return run;
  }

  function view() {
    if (!run) return null;
    const all = steps(), i = run.phase === "countdown" ? run.pending : run.step, s = all[i] || {};
    // prochain arrêt et temps restant avant lui
    let nextStop = null;
    if (run.phase === "cooking") {
      let inMs = Math.max(0, run.remaining);
      for (let k = run.step + 1; k < all.length; k++) {
        const x = all[k];
        if (x.stop === "auto") { inMs += x.machine.seconds * 1000; continue; }
        nextStop = { text: x.stop === "end" ? "Fin de la recette" : x.text, inMs };
        break;
      }
    }
    let chained = 1;
    while (all[run.step + chained] && all[run.step + chained].stop === "auto") chained++;
    const nxt = all[i + 1];
    return {
      recipeId: run.r.id, startedAt: run.startedAt, title: run.r.title, step: i, steps: all.length, phase: run.phase, text: s.text || "",
      setting: settingOf(s), remainingMs: Math.max(0, Math.round(run.remaining)), stepMs: run.stepMs,
      countdown: Math.ceil(run.countdownMs / 1000), add: run.add, lidCycled: run.lidCycled,
      next: nxt ? nxt.text : "", nextStop, chained, finish: run.finish, timerMinutes: s.timerMinutes || 0, message: run.message, from: run.from,
    };
  }

  return { start, control, tick, view };
}

module.exports = { classify, analyze, prepare, summary, detail, createEngine, norm, safe, settingPrint, toCheck, REVIEW_REFUSAL };
