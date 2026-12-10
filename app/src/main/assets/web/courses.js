/* Bae best bae cuisine — courses, prix et régimes.
 *  - shopOf(item)          : où l'acheter (magasin, rayon) et prix moyen estimé de la quantité utilisée
 *  - recipeCost(r)         : coût estimé d'une recette
 *  - DIETS / dietOK()      : régimes (sans porc, halal, végétarien, vegan, sans gluten, sans lactose…)
 *  - planWeek()            : repas de la semaine qui partagent leurs ingrédients frais (moins de gaspillage)
 *  - shoppingList()        : liste de courses regroupée par magasin et rayon, quantités additionnées
 * Les prix sont des moyennes estimées en supermarché en France (marques distributeur), pas des prix relevés. */
(function () {
  "use strict";
  const norm = (s) => (s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/œ/g, "oe").replace(/æ/g, "ae").replace(/[’ʼ]/g, "'");

  // ---------------------------------------------------------------- où acheter, prix moyen
  // [motif, libellé, magasin, rayon, prix €, par ("kg" | "l" | "u"), poids d'une pièce (g), placard ?]
  const SM = "Supermarché";
  const P = [
    [/^(blancs?|filets?|escalopes?) de poulet|^poulet/, "Poulet (blanc)", SM, "Boucherie", 12, "kg", 150],
    [/^hauts? de cuisse|^cuisses? de poulet/, "Cuisses de poulet", SM, "Boucherie", 7, "kg", 200],
    [/^dinde|^escalope de dinde/, "Dinde", SM, "Boucherie", 11, "kg", 150],
    [/^boeuf hache|^steak hache|^viande hachee/, "Bœuf haché", SM, "Boucherie", 12, "kg", 125],
    [/^boeuf|^rumsteck|^faux-filet|^bavette|^paleron/, "Bœuf", SM, "Boucherie", 18, "kg", 150],
    [/^veau/, "Veau", SM, "Boucherie", 22, "kg", 150],
    [/^agneau|^epaule d.agneau|^gigot/, "Agneau", "Boucherie", "Boucherie", 20, "kg", 150],
    [/^porc hache/, "Porc haché", SM, "Boucherie", 9, "kg", 125],
    [/^porc|^echine|^filet mignon|^poitrine de porc/, "Porc", SM, "Boucherie", 10, "kg", 150],
    [/^lardons?/, "Lardons", SM, "Frais (charcuterie)", 12, "kg", 0],
    [/^jambon/, "Jambon", SM, "Frais (charcuterie)", 15, "kg", 40],
    [/^chorizo/, "Chorizo", SM, "Frais (charcuterie)", 16, "kg", 0],
    [/^bacon/, "Bacon", SM, "Frais (charcuterie)", 18, "kg", 15],
    [/^saucisses?|^merguez|^chipolatas?/, "Saucisses", SM, "Boucherie", 10, "kg", 60],
    [/^saumon|^paves? de saumon/, "Saumon", SM, "Poissonnerie", 25, "kg", 125],
    [/^cabillaud|^dos de cabillaud/, "Cabillaud", SM, "Poissonnerie", 22, "kg", 130],
    [/^colin|^lieu|^merlu|^poisson blanc/, "Poisson blanc", SM, "Poissonnerie", 15, "kg", 130],
    [/^crevettes?/, "Crevettes", SM, "Surgelés", 20, "kg", 10],
    [/^thon/, "Thon en boîte", SM, "Épicerie salée", 14, "kg", 0],
    [/^moules?/, "Moules", SM, "Poissonnerie", 6, "kg", 0],
    [/^tofu/, "Tofu", SM, "Frais (végétal)", 9, "kg", 0],
    [/^oeufs?|^jaunes? d.oeufs?|^blancs? d.oeufs?/, "Œufs", SM, "Crèmerie", .3, "u", 60],
    [/^lait de coco/, "Lait de coco", SM, "Monde (Asie)", 4.5, "l", 0],
    [/^creme de coco/, "Crème de coco", SM, "Monde (Asie)", 6, "l", 0],
    [/^lait/, "Lait", SM, "Crèmerie", 1.1, "l", 0],
    [/^creme/, "Crème", SM, "Crèmerie", 4.5, "l", 0],
    [/^beurre de cacahuete/, "Beurre de cacahuète", SM, "Épicerie sucrée", 9, "kg", 0],
    [/^beurre/, "Beurre", SM, "Crèmerie", 10, "kg", 0],
    [/^yaourt grec|^skyr/, "Yaourt grec", SM, "Crèmerie", 5, "kg", 0],
    [/^yaourts?/, "Yaourt nature", SM, "Crèmerie", 2.5, "kg", 125],
    [/^fromage blanc/, "Fromage blanc", SM, "Crèmerie", 3, "kg", 0],
    [/^fromage frais|^philadelphia|^ricotta/, "Fromage frais", SM, "Crèmerie", 9, "kg", 0],
    [/^mascarpone/, "Mascarpone", SM, "Crèmerie", 9, "kg", 0],
    [/^parmesan|^grana|^pecorino/, "Parmesan", SM, "Crèmerie", 22, "kg", 0],
    [/^mozzarella/, "Mozzarella", SM, "Crèmerie", 10, "kg", 125],
    [/^feta/, "Feta", SM, "Crèmerie", 13, "kg", 0],
    [/^emmental|^gruyere|^comte|^cheddar|^fromage rape/, "Fromage râpé", SM, "Crèmerie", 12, "kg", 0],
    [/^chevre/, "Chèvre", SM, "Crèmerie", 16, "kg", 0],
    [/^paneer/, "Paneer", "Épicerie indienne", "Frais", 18, "kg", 0],
    [/^pommes? de terre/, "Pommes de terre", SM, "Fruits et légumes", 1.6, "kg", 150],
    [/^patates? douces?/, "Patate douce", SM, "Fruits et légumes", 3, "kg", 300],
    [/^oignons? rouges?/, "Oignon rouge", SM, "Fruits et légumes", 2.5, "kg", 150],
    [/^oignons? nouveaux?|^ciboules?/, "Oignons nouveaux", SM, "Fruits et légumes", 1.5, "u", 20],
    [/^oignons?/, "Oignons", SM, "Fruits et légumes", 2, "kg", 150],
    [/^echalotes?/, "Échalotes", SM, "Fruits et légumes", 5, "kg", 30],
    [/^ail|^gousses? d.ail/, "Ail", SM, "Fruits et légumes", 10, "kg", 6],
    [/^gingembre/, "Gingembre", SM, "Fruits et légumes", 10, "kg", 20],
    [/^carottes?/, "Carottes", SM, "Fruits et légumes", 1.5, "kg", 120],
    [/^courgettes?/, "Courgettes", SM, "Fruits et légumes", 2.8, "kg", 250],
    [/^aubergines?/, "Aubergines", SM, "Fruits et légumes", 3.5, "kg", 300],
    [/^poivrons?/, "Poivrons", SM, "Fruits et légumes", 4, "kg", 180],
    [/^tomates? cerises?/, "Tomates cerises", SM, "Fruits et légumes", 7, "kg", 15],
    [/^tomates? (concassees|pelees)|^coulis de tomate|^passata/, "Tomates en conserve", SM, "Épicerie salée", 2.5, "kg", 0],
    [/^concentre de tomate/, "Concentré de tomate", SM, "Épicerie salée", 8, "kg", 0],
    [/^tomates?/, "Tomates", SM, "Fruits et légumes", 3.5, "kg", 120],
    [/^champignons?/, "Champignons", SM, "Fruits et légumes", 6, "kg", 20],
    [/^epinards?/, "Épinards", SM, "Fruits et légumes", 6, "kg", 0],
    [/^poireaux?/, "Poireaux", SM, "Fruits et légumes", 3, "kg", 250],
    [/^brocolis?/, "Brocoli", SM, "Fruits et légumes", 3.5, "kg", 400],
    [/^chou-fleur|^chou fleur/, "Chou-fleur", SM, "Fruits et légumes", 2.5, "u", 800],
    [/^chou/, "Chou", SM, "Fruits et légumes", 2, "kg", 800],
    [/^potiron|^butternut|^potimarron|^courge/, "Courge", SM, "Fruits et légumes", 2.5, "kg", 1200],
    [/^concombres?/, "Concombre", SM, "Fruits et légumes", 1, "u", 300],
    [/^salade|^laitue|^roquette|^mache/, "Salade", SM, "Fruits et légumes", 1.5, "u", 250],
    [/^celeri/, "Céleri", SM, "Fruits et légumes", 3, "kg", 100],
    [/^haricots verts/, "Haricots verts", SM, "Surgelés", 4, "kg", 0],
    [/^petits pois/, "Petits pois", SM, "Surgelés", 4, "kg", 0],
    [/^mais/, "Maïs", SM, "Épicerie salée", 5, "kg", 0],
    [/^avocats?/, "Avocats", SM, "Fruits et légumes", 1, "u", 200],
    [/^citrons? verts?/, "Citron vert", SM, "Fruits et légumes", .5, "u", 70],
    [/^citrons?/, "Citron", SM, "Fruits et légumes", .5, "u", 120],
    [/^oranges?/, "Oranges", SM, "Fruits et légumes", 2.5, "kg", 200],
    [/^pommes?/, "Pommes", SM, "Fruits et légumes", 2.5, "kg", 150],
    [/^poires?/, "Poires", SM, "Fruits et légumes", 3, "kg", 170],
    [/^bananes?/, "Bananes", SM, "Fruits et légumes", 2, "kg", 120],
    [/^fraises?/, "Fraises", SM, "Fruits et légumes", 9, "kg", 15],
    [/^framboises?|^fruits rouges/, "Fruits rouges", SM, "Surgelés", 10, "kg", 0],
    [/^mangues?/, "Mangue", SM, "Fruits et légumes", 2, "u", 400],
    [/^ananas/, "Ananas", SM, "Fruits et légumes", 3, "u", 1000],
    [/^persil|^coriandre|^basilic|^menthe|^aneth|^ciboulette|^estragon|^cerfeuil/, "Herbes fraîches", SM, "Fruits et légumes", 1.2, "u", 30],
    [/^citronnelle|^galanga|^feuilles? de citron kaffir|^kaffir/, "Citronnelle, galanga, kaffir", "Épicerie asiatique", "Frais", 1.5, "u", 30],
    [/^riz basmati|^riz jasmin|^riz long|^riz$/, "Riz", SM, "Épicerie salée", 2.5, "kg", 0],
    [/^riz rond|^riz arborio|^riz a risotto|^riz japonais|^riz gluant/, "Riz rond / risotto", SM, "Épicerie salée", 3.5, "kg", 0],
    [/^pates|^spaghettis?|^tagliatelles?|^penne|^macaronis?|^fusilli|^lasagnes?|^fettuccines?|^linguines?|^farfalles?|^coquillettes|^rigatoni|^orzo|^gnocchis?/, "Pâtes", SM, "Épicerie salée", 2, "kg", 0],
    [/^fecule|^maizena|^amidon/, "Fécule", SM, "Épicerie sucrée", 4, "kg", 0, true],
    [/^laurier|^bouquet garni|^thym|^romarin|^sauge/, "Herbes sèches", SM, "Épicerie salée", 30, "kg", 0, true],
    [/^bouillon de |^fond de /, "Bouillon", SM, "Épicerie salée", .2, "u", 10, true],
    [/^chapelure|^panure/, "Chapelure", SM, "Épicerie salée", 4, "kg", 0, true],
    [/^olives?/, "Olives", SM, "Épicerie (apéritif)", 9, "kg", 0],
    [/^capres/, "Câpres", SM, "Épicerie salée", 15, "kg", 0, true],
    [/^cornichons?/, "Cornichons", SM, "Épicerie salée", 6, "kg", 0],
    [/^raisins secs|^fruits secs|^dattes|^pruneaux|^abricots secs/, "Fruits séchés", SM, "Épicerie sucrée", 10, "kg", 0],
    [/^lait concentre/, "Lait concentré", SM, "Épicerie sucrée", 6, "kg", 0],
    [/^yaourt/, "Yaourt", SM, "Crèmerie", 2.5, "kg", 125],
    [/^creme fraiche|^creme epaisse|^creme liquide/, "Crème", SM, "Crèmerie", 4.5, "l", 0],
    [/^pois casses|^lentilles corail/, "Légumes secs", SM, "Épicerie salée", 3, "kg", 0],
    [/^radis/, "Radis", SM, "Fruits et légumes", 1.5, "u", 250],
    [/^fenouil/, "Fenouil", SM, "Fruits et légumes", 3.5, "kg", 300],
    [/^navets?|^panais|^betteraves?|^celeri-rave/, "Légumes racines", SM, "Fruits et légumes", 2.5, "kg", 250],
    [/^haricots? (plats|beurre)|^feves?|^edamame/, "Légumineuses fraîches", SM, "Surgelés", 4, "kg", 0],
    [/^canard|^magret/, "Canard", SM, "Boucherie", 20, "kg", 300],
    [/^lapin/, "Lapin", SM, "Boucherie", 13, "kg", 300],
    [/^calamars?|^encornets?|^saint-jacques|^noix de saint/, "Fruits de mer", SM, "Surgelés", 22, "kg", 0],
    [/^truite|^sardines?|^maquereaux?|^dorade|^bar\b/, "Poisson", SM, "Poissonnerie", 16, "kg", 150],
    [/^lait vegetal|^boisson vegetale|^creme vegetale|^creme de soja/, "Végétal", SM, "Frais (végétal)", 3, "l", 0],
    [/^jus de citron/, "Citron", SM, "Fruits et légumes", .5, "u", 40],
    [/^graines|^sesame/, "Graines", SM, "Épicerie salée", 10, "kg", 0, true],
    [/^cerneaux de noix/, "Fruits secs", SM, "Épicerie (apéritif)", 18, "kg", 0],
    [/^asperges?/, "Asperges", SM, "Fruits et légumes", 9, "kg", 30],
    [/^flocons d.avoine/, "Flocons d'avoine", SM, "Petit-déjeuner", 3, "kg", 0, true],
    [/^extrait de vanille|^gousses? de vanille|^arome/, "Vanille", SM, "Épicerie sucrée", 3, "u", 10, true],
    [/^feuilles? de gelatine|^gelatine/, "Gélatine", SM, "Épicerie sucrée", .25, "u", 2, true],
    [/^bicarbonate|^poudre a lever|^fixe chantilly|^poudre pour flan|^colorant/, "Aides pâtissières", SM, "Épicerie sucrée", .4, "u", 10, true],
    [/^rhum|^cognac|^calvados|^kirsch|^liqueur|^amaretto|^porto/, "Alcool de cuisine", SM, "Cave", 18, "l", 0],
    [/^sirop d.erable|^sirop d.agave|^sirop/, "Sirop", SM, "Épicerie sucrée", 15, "l", 0, true],
    [/^babeurre|^lait ribot/, "Babeurre", SM, "Crèmerie", 2, "l", 0],
    [/^marjolaine|^herbes|^fines herbes|^origan frais/, "Herbes fraîches", SM, "Fruits et légumes", 1.2, "u", 30],
    [/^flocons de piment|^baies|^grains de poivre|^genievre|^batons? de cannelle/, "Épices", SM, "Épicerie salée", 40, "kg", 0, true],
    [/^lard/, "Lard", SM, "Frais (charcuterie)", 14, "kg", 0],
    [/^sauce worcestershire|^tabasco|^sriracha/, "Sauces", SM, "Épicerie salée", 15, "l", 0, true],
    [/^cafe|^expresso/, "Café", SM, "Petit-déjeuner", 14, "kg", 0, true],
    [/^anchois/, "Anchois", SM, "Épicerie salée", 30, "kg", 0],
    [/^abricots?|^peches?|^prunes?|^cerises?|^raisins?/, "Fruits", SM, "Fruits et légumes", 4, "kg", 60],
    [/^fromage/, "Fromage", SM, "Crèmerie", 15, "kg", 0],
    [/^petits? pains?|^pain de mie|^brioche/, "Pain", "Boulangerie", "Boulangerie", 5, "kg", 60],
    [/^nouilles de riz|^vermicelles de riz/, "Nouilles de riz", SM, "Monde (Asie)", 6, "kg", 0],
    [/^nouilles/, "Nouilles", SM, "Monde (Asie)", 6, "kg", 0],
    [/^semoule|^couscous/, "Semoule", SM, "Épicerie salée", 2, "kg", 0],
    [/^boulgour|^quinoa/, "Boulgour / quinoa", SM, "Épicerie salée", 5, "kg", 0],
    [/^lentilles/, "Lentilles", SM, "Épicerie salée", 3, "kg", 0],
    [/^pois chiches/, "Pois chiches", SM, "Épicerie salée", 3, "kg", 0],
    [/^haricots (rouges|blancs|noirs)/, "Haricots secs ou en boîte", SM, "Épicerie salée", 3, "kg", 0],
    [/^farine/, "Farine", SM, "Épicerie sucrée", 1, "kg", 0, true],
    [/^sucre glace/, "Sucre glace", SM, "Épicerie sucrée", 2.5, "kg", 0, true],
    [/^sucre|^cassonade|^vergeoise/, "Sucre", SM, "Épicerie sucrée", 1.3, "kg", 0, true],
    [/^miel/, "Miel", SM, "Épicerie sucrée", 12, "kg", 0, true],
    [/^chocolat/, "Chocolat", SM, "Épicerie sucrée", 12, "kg", 0],
    [/^cacao/, "Cacao", SM, "Épicerie sucrée", 12, "kg", 0, true],
    [/^levure/, "Levure", SM, "Épicerie sucrée", .4, "u", 10, true],
    [/^amandes?|^noisettes?|^noix|^pistaches?|^pignons?|^cacahuetes?/, "Fruits secs", SM, "Épicerie (apéritif)", 18, "kg", 0],
    [/^pain|^baguette/, "Pain", "Boulangerie", "Boulangerie", 4, "kg", 250],
    [/^pate (feuilletee|brisee|sablee)/, "Pâte à tarte", SM, "Frais", 1.6, "u", 230],
    [/^huile d.olive/, "Huile d'olive", SM, "Épicerie salée", 10, "l", 0, true],
    [/^huile/, "Huile", SM, "Épicerie salée", 3, "l", 0, true],
    [/^vinaigre/, "Vinaigre", SM, "Épicerie salée", 3, "l", 0, true],
    [/^sauce soja|^tamari/, "Sauce soja", SM, "Monde (Asie)", 8, "l", 0, true],
    [/^sauce (poisson|huitre|hoisin)|^nuoc/, "Sauce poisson / huître", SM, "Monde (Asie)", 10, "l", 0, true],
    [/^pate de curry|^gochujang|^doubanjiang|^miso|^mirin|^kimchi/, "Condiment asiatique", "Épicerie asiatique", "Condiments", 15, "kg", 0, true],
    [/^lait de soja|^lait d.avoine|^lait d.amande/, "Lait végétal", SM, "Frais (végétal)", 2, "l", 0],
    [/^vin/, "Vin", SM, "Cave", 7, "l", 0],
    [/^bouillon|^cubes? de bouillon|^cube/, "Bouillon cube", SM, "Épicerie salée", .2, "u", 10, true],
    [/^moutarde/, "Moutarde", SM, "Épicerie salée", 4, "kg", 0, true],
    [/^ketchup|^mayonnaise/, "Sauces", SM, "Épicerie salée", 5, "kg", 0, true],
    [/^tahini|^puree de sesame/, "Tahini", "Épicerie orientale", "Épicerie", 14, "kg", 0, true],
    [/^harissa|^ras el hanout|^frik|^melasse de grenade/, "Épices et condiments orientaux", "Épicerie orientale", "Épices", 20, "kg", 0, true],
    [/^sel|^poivre|^paprika|^cumin|^curry|^curcuma|^cannelle|^muscade|^origan|^herbes de provence|^thym|^laurier|^piment|^garam|^epices?|^gingembre moulu|^coriandre moulue|^safran|^cardamome|^clous? de girofle|^anis|^vanille|^sucre vanille|^carvi/, "Épices", SM, "Épicerie salée", 40, "kg", 0, true],
    [/^eau/, "Eau", "Robinet", "", 0, "l", 0, true],
  ];
  // unités → grammes / millilitres / pièces
  const UNITS = [
    [/^kg$/, "g", 1000], [/^g$|^gr$|^grammes?$/, "g", 1], [/^mg$/, "g", .001],
    [/^l$|^litres?$/, "ml", 1000], [/^dl$/, "ml", 100], [/^cl$/, "ml", 10], [/^ml$/, "ml", 1],
    [/^c\. ?a ?s\.?|^c\.s\.?$|^cs$|^cuil(?:leres?)?\.? a soupe|^c\. a soupe/, "g", 15], [/^c\. ?a ?c\.?|^c\.c\.?$|^cc$|^cuil(?:leres?)?\.? a cafe|^c\. a cafe/, "g", 5],
    [/^pincees?$/, "g", .5], [/^gousses?$/, "g", 6], [/^sachets?$/, "g", 10], [/^boites?$/, "g", 400], [/^tranches?$/, "g", 30],
    [/^poignees?$/, "g", 25], [/^morceaux?$/, "g", 20], [/^batons?$/, "g", 3], [/^brins?$/, "g", 2], [/^tiges?$/, "g", 15], [/^feuilles?$/, "g", 2],
    [/^verres?$/, "ml", 200], [/^bottes?$/, "u", 1], [/^pieces?$|^portions?$|^cm$|^$/, "u", 1],
  ];
  // chez Lidl l'unité est souvent dans le nom : « brins de coriandre », « feuilles de laurier », « filets de poulet »
  const PREFIX = /^(brins?|feuilles?|gousses?|tranches?|pincees?|boites?|sachets?|bottes?|morceaux?|poignees?|tiges?|branches?|bouquets?|tablettes?|carres?|cubes?|pots?|briques?|verres?|filets?|pavés?|paves?|zestes?|jus) (de |d'|d’)/;
  function split(it) {
    const n = norm(it.name).trim(), m = PREFIX.exec(n);
    if (!m) return { name: n, unit: it.unit };
    const u = m[1], rest = n.slice(m[0].length);
    // « filets / pavés de poulet » : ce sont des pièces de viande, pas une unité de mesure
    return { name: rest, unit: it.unit || (/^(filets?|paves?|pavés?|jus|zestes?)$/.test(u) ? "" : u) };
  }
  function qtyOf(it) {
    const q = String(it.qty || "").replace(",", ".").trim();
    let n = 0;
    const fr = /^(\d+)\/(\d+)$/.exec(q), rg = /^([\d.]+)\s*(?:-|a|à)\s*([\d.]+)$/.exec(q);
    if (fr) n = +fr[1] / +fr[2]; else if (rg) n = +rg[2]; else n = parseFloat(q) || 0;
    if (!n) return null;
    const u = norm(it.unit).trim();
    for (const [re, kind, f] of UNITS) if (re.test(u)) return { kind, n: n * f };
    return { kind: "u", n };
  }
  function entryOf(name) {
    const n = norm(name).replace(/^(de |d'|du |des |la |le |les )/, "").trim();
    for (const e of P) if (e[0].test(n)) return e;
    return null;
  }
  // quantité ramenée à l'unité de prix (grammes, millilitres ou pièces)
  function toBase(q, e) {
    if (!q) return null;
    if (e && e[5] === "u") return { kind: "u", n: q.kind === "u" ? q.n : e[6] ? q.n / e[6] : q.n };
    if (e && e[5] === "l" && q.kind === "g") return { kind: "ml", n: q.n };   // liquide pesé : 1 g ≈ 1 ml, fusionné avec les ml
    if (q.kind === "u") return e && e[6] ? { kind: e[5] === "l" ? "ml" : "g", n: q.n * e[6] } : q;
    return q;
  }
  function costOf(b, e) {
    if (!b || !e) return 0;
    if (e[5] === "u") return b.kind === "u" ? b.n * e[4] : 0;
    if (b.kind === "u") return 0;
    return b.n / 1000 * e[4];
  }
  function shopOf(it) {
    const sp = split({ qty: it.qty, unit: it.unit, name: it.orig || it.name }), e = entryOf(sp.name);
    if (!e) return null;
    const b = toBase(qtyOf({ qty: it.qty, unit: sp.unit }), e);
    return { label: e[1], store: e[2], aisle: e[3], euros: costOf(b, e), pantry: !!e[7] };
  }
  // kcal « par portion » donné pour la recette entière (bocal de pâte à tartiner, pain, pâte, sauce de base…) : valeur peu fiable
  const BATCH_PLAT = /^(sauces et bases|bases sucrees|pains|confiseries)$/;
  function isBatchKcal(r) {
    const k = +r.kcal || (r.nutrition && +r.nutrition.kcal) || 0, s = +r.servings || 1;
    return k > 1500 || (k > 1000 && s <= 2) || (k > 700 && s <= 3 && BATCH_PLAT.test(norm(r.plat || "")));
  }
  const kcalOf = (r) => (r.kcal > 0 && !isBatchKcal(r)) ? r.kcal : 0;   // 0 = inconnu (filtres et planning l'ignorent)
  const euro = (x) => {
    const s = x >= 10 ? String(Math.round(x)) : (window.I18n && window.I18n.lang() === "en" ? x.toFixed(2) : x.toFixed(2).replace(".", ","));
    return s + " €";
  };
  function recipeCost(r) {
    let t = 0, known = 0, all = 0;
    for (const g of r.ingredients || []) for (const it of g.items) { all++; const s = shopOf(it); if (s) { known++; t += s.euros; } }
    return { euros: t, coverage: all ? known / all : 0 };
  }

  // ---------------------------------------------------------------- régimes
  // les mots composés trompeurs sont retirés avant le test (« lait de coco » n'est pas du lait)
  // (« beurre de cacahuète » garde « cacahuete » : c'est de l'arachide ; « caviar d'aubergine » n'est pas du poisson)
  const clean = (kw) => kw.replace(/lait de coco|creme de coco|lait (de soja|d.avoine|d.amande|vegetal)|beurre de cacahuete|noix de coco|noix de muscade|noix de cajou|caviar d.aubergines?|caviar de (tomates?|lentilles|courgettes?|poivrons?|legumes|betteraves?)|mayonnaises? vegan\w*|vinaigre de (cidre|xeres)/g,
    (m) => m.startsWith("noix de cajou") ? "cajou" : m.startsWith("beurre de cacahuete") ? " cacahuete " : m.startsWith("caviar") ? " aubergine " : m.startsWith("vinaigre") ? " vinaigre " : " ");
  const PORC = /porc|lardon|jambon|chorizo|bacon|saucisse|echine|pancetta|guanciale|\blard\b|rillette|saucisson|chipolata|knack|coppa|gelatine|saindoux|cervelas|salami|andouill|boudin|mortadelle|\bspeck\b|pepperoni/;
  const ALCOOL = /\bvin\b|biere|rhum|cognac|whisky|liqueur|porto|calvados|kirsch|amaretto|marsala|vodka|\bsake\b|mirin|\bcidre\b|champagne|prosecco|vermouth|pastis|cointreau|grand marnier|armagnac|creme de cassis|limoncello|tequila|\bgin\b|madere|\bxeres\b|sherry|triple sec/;
  const VIANDE = /poulet|volaille|boeuf|veau|porc|agneau|mouton|dinde|canard|lapin|jambon|lardon|chorizo|bacon|saucisse|merguez|steak|viande|gelatine|\blard\b|saindoux|cervelas|salami|andouill|boudin|mortadelle|\bspeck\b|pepperoni|pancetta|coppa|guanciale|rillette|saucisson|chipolata|knack|magret|foie gras|caille|pintade|chevreuil|\bcerf\b|sanglier|gibier|\boie\b|\brognons?\b|kebab|bresaola|echine/;
  const POISSON = /poisson|saumon|thon|cabillaud|colin|lieu|merlu|dorade|truite|sardine|maquereau|anchois|crevette|moule|calamar|saint-jacques|fruits de mer|sauce poisson|nuoc|surimi|gambas|langoustine|homard|crabe|ecrevisse|huitre|palourde|seiche|poulpe|encornet|\bbar\b|\blottes?\b|rouget|hareng|haddock|eglefin|fletan|turbot|pangasius|tilapia|tarama|dashi|bonite|caviar|oeufs de (lump|saumon|truite)|bisque|\bbrochets?\b|sandre|espadon|bulot|oursin|katsuobushi|petoncle|coquillage|crustace|st-jacques|saint jacques|st jacques|praire|bigorneau|supion|chipiron|tourteau|araignee de mer|rollmops|lompe|anguille|eperlan|sebaste|roussette|clams?\b|\bsoles?\b|\braies?\b|\bperches?\b|limande|carrelet|grenadier|\bmulets?\b|\bomble/;
  const LAIT = /\blait\b|creme|beurre|fromage|yaourt|mascarpone|parmesan|mozzarella|emmental|gruyere|comte|feta|ricotta|chevre|cheddar|paneer|ghee|lactose|burrata|gorgonzola|roquefort|camembert|\bbrie\b|reblochon|raclette|tomme|pecorino|grana padano|skyr|petits?[- ]suisses?|kefir|chantilly|bechamel|gouda|\bedam\b|boursin|halloumi|mimolette|cantal|lactoserum/;
  const GLUTEN = /farine|pates|spaghetti|tagliatelle|penne|macaroni|lasagne|nouilles(?! de (riz|patate|konjac|soja))|pain|baguette|semoule|couscous|boulgour|chapelure|biscuit|\bble\b|orge|seigle|epeautre|sauce soja|pate (feuilletee|brisee|sablee|a pizza|filo|brick)|\bfilo\b|\bbrick\b|cannelloni|ravioli|tortellini|fideo|vermicelles(?! (de riz|de soja|de marrons?|chocolat|de chocolat|en chocolat|au chocolat|en sucre))|brioche|gnocchi|croutons|avoine|panko|\budon\b|ramen|seitan|biscotte|speculoos|crackers|blinis|biere|\bmalt|wraps?\b|tortillas? de ble|vermicelles de ble|cookies|gaufrette/;
  const DIETS = [
    { id: "sansporc", label: "Sans porc", test: (k) => !PORC.test(k) },
    { id: "halal", label: "Halal (sans porc ni alcool)", test: (k) => !PORC.test(k) && !ALCOOL.test(k), note: "Viande halal à acheter en boucherie halal." },
    { id: "vege", label: "Végétarien", test: (k) => !VIANDE.test(k) && !POISSON.test(k) },
    { id: "vegan", label: "Vegan", test: (k, r) => (r.tagsN || []).includes("vegan") || (!VIANDE.test(k) && !POISSON.test(k) && !LAIT.test(k) && !/oeuf|miel/.test(k)) },
    { id: "sansgluten", label: "Sans gluten", test: (k, r) => (r.tagsN || []).includes("sans gluten") || !GLUTEN.test(k) },
    { id: "sanslactose", label: "Sans lactose", test: (k) => !LAIT.test(k) },
    { id: "sansalcool", label: "Sans alcool", test: (k) => !ALCOOL.test(k) },
    { id: "sanspoisson", label: "Sans poisson ni fruits de mer", test: (k) => !POISSON.test(k) },
    { id: "sanscoque", label: "Sans fruits à coque", test: (k) => !/amande|noisette|\bnoix\b|cajou|pistache|pecan|pignon|pralin|macadamia|nougat|frangipane|massepain|gianduja|pate a tartiner (au chocolat|aux noisettes|chocolat)|nutella|amaretti|fruits a coque/.test(k) },
    { id: "sansarachide", label: "Sans arachide", test: (k) => !/arachide|cacahuete|satay|\bsate\b/.test(k) },
    { id: "sansoeuf", label: "Sans œuf", test: (k) => !/oeuf|mayonnaise|meringue|aioli|genoise|biscuits? a la cuillere|boudoirs?|(pates|tagliatelles|lasagnes) fraiches|brioche/.test(k) },
    // les 4 derniers allergènes majeurs de l'UE (avec gluten, lait, œuf, poisson, fruits à coque, arachide, alcool déjà couverts)
    { id: "sanssesame", label: "Sans sésame", test: (k) => !/sesame|tahin|tahini|houmous|hummus|halva|gomasio|za'?atar|furikake/.test(k) },
    { id: "sanssoja", label: "Sans soja", test: (k) => !/\bsoja\b|\bsoya\b|tofu|tempeh|edamame|miso|tamari|teriyaki|sauce hoisin|hoisin|natto|shoyu|yuba/.test(k) },
    { id: "sansceleri", label: "Sans céleri", test: (k) => !/celeri|celery|sel de celeri|bouquet garni/.test(k) },
    { id: "sansmoutarde", label: "Sans moutarde", test: (k) => !/moutarde|mustard|graines de moutarde|vinaigrette|sauce (gribiche|remoulade|dijonnaise)|remoulade|garam masala|panch phoron|ras el hanout|curry en poudre/.test(k) },
  ];
  function dietOK(r, ids) {
    if (!ids || !ids.length) return true;
    const k = clean(" " + (r.kw || "") + " ");
    return ids.every((id) => { const d = DIETS.find((x) => x.id === id); return !d || d.test(k, r); });
  }
  // ingrédients d'une fiche qui posent problème pour les régimes choisis
  function dietIssues(r, ids) {
    const out = [];
    if (!ids || !ids.length) return out;
    for (const g of r.ingredients || []) for (const it of g.items) {
      const k = clean(" " + norm(it.orig || it.name) + " ");
      const bad = ids.map((id) => DIETS.find((x) => x.id === id)).filter((d) => d && !d.test(k, {}));
      if (bad.length) out.push({ item: it, diets: bad.map((d) => (window.I18n ? window.I18n.t(d.label) : d.label)) });
    }
    return out;
  }

  // ---------------------------------------------------------------- repas de la semaine
  const FRESH = /creme|lait|yaourt|fromage|feta|mozzarella|ricotta|persil|coriandre|basilic|ciboulette|menthe|aneth|courgette|poivron|epinard|champignon|tomate|carotte|poireau|brocoli|chou|aubergine|salade|concombre|citron|gingembre|celeri|avocat|poulet|boeuf|porc|agneau|dinde|saumon|cabillaud|crevette|lardon|jambon|tofu|patate|potiron|butternut/;
  const PROT = [["poulet", /poulet|volaille|dinde/], ["bœuf", /boeuf|veau|steak/], ["porc", /porc|lardon|jambon|chorizo|saucisse/], ["agneau", /agneau|mouton|merguez/], ["poisson", /saumon|thon|cabillaud|colin|poisson|crevette|lieu|merlu|moule/]];
  const protOf = (r) => { for (const [n, re] of PROT) if (re.test(r.kw)) return n; return "végé"; };
  const tokens = (r) => new Set(r.kw.split(/[^a-z]+/).filter((w) => w.length > 3 && FRESH.test(w)));
  // ---------------------------------------------------------------- saisons (fruits et légumes en France, mois 1 à 12)
  const R = (a, b) => { const out = []; for (let m = a; ; m = m % 12 + 1) { out.push(m); if (m === b) break; } return out; };
  const SEASON = [
    ["tomate", R(6, 9)], ["courgette", R(6, 9)], ["aubergine", R(7, 9)], ["poivron", R(7, 9)], ["concombre", R(5, 9)], ["haricots verts", R(6, 9)],
    ["fraise", R(4, 7)], ["framboise", R(6, 9)], ["cerise", R(5, 7)], ["abricot", R(6, 8)], ["peche", R(6, 9)], ["melon", R(6, 9)], ["pasteque", R(7, 8)],
    ["prune", R(7, 9)], ["figue", R(8, 10)], ["raisin", R(8, 10)], ["mais", R(7, 9)], ["petits pois", R(5, 7)], ["asperge", R(3, 6)], ["radis", R(3, 6)],
    ["artichaut", R(5, 9)], ["feve", R(5, 7)], ["epinard", R(9, 5)], ["pomme", R(9, 4)], ["poire", R(9, 2)], ["potiron", R(9, 2)], ["courge", R(9, 2)],
    ["butternut", R(9, 2)], ["potimarron", R(9, 2)], ["poireau", R(9, 4)], ["chou", R(9, 3)], ["chou-fleur", R(10, 4)], ["brocoli", R(6, 11)],
    ["betterave", R(6, 3)], ["navet", R(10, 3)], ["panais", R(10, 3)], ["celeri", R(9, 3)], ["endive", R(10, 4)], ["mache", R(10, 3)],
    ["clementine", R(11, 2)], ["mandarine", R(11, 2)], ["orange", R(12, 4)], ["kiwi", R(11, 4)], ["rhubarbe", R(4, 6)], ["fenouil", R(6, 11)],
    ["topinambour", R(10, 3)], ["chataigne", R(10, 12)], ["coing", R(9, 11)], ["myrtille", R(7, 9)], ["groseille", R(6, 8)], ["citrouille", R(9, 12)],
  ];
  const MONTHS = ["janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"];
  // { in: produits de saison utilisés, out: produits hors saison } d'après la liste des ingrédients
  // mémorisé par recette (même mois, même texte) : appelé des milliers de fois par rendu (étagère, tri, filtres)
  const SEASON_MEMO = new WeakMap();
  function seasonOf(r, month) {
    const m = month || new Date().getMonth() + 1, c = SEASON_MEMO.get(r);
    if (c && c.m === m && c.kw === r.kw) return c.v;
    const v = seasonCalc(r, m);
    SEASON_MEMO.set(r, { m, kw: r.kw, v });
    return v;
  }
  function seasonCalc(r, m) {
    const k = " " + (r.kw || "").replace(/tomates? cerises?/g, "tomate") + " ";   // tomates cerises ≠ cerises
    const inS = [], outS = [];
    for (const [p, months] of SEASON) if (k.includes(" " + p) && !(p === "pomme" && /pommes? de terre/.test(k))) (months.includes(m) ? inS : outS).push(p);
    return { in: inS, out: outS, ok: inS.length > 0 && outS.length === 0 };
  }
  const seasonalNow = (month) => SEASON.filter(([, ms]) => ms.includes(month || new Date().getMonth() + 1)).map(([p]) => p);

  const MAIN = /poulet|boeuf|porc|agneau|veau|dinde|canard|saumon|cabillaud|thon|poisson|crevette|colin|tofu|lentille|pois chiche|haricot|pates|spaghetti|tagliatelle|riz|pomme de terre|quinoa|semoule|boulgour|nouille|gnocchi|lasagne|oeuf/;
  function rng(seed) { let s = seed >>> 0 || 1; return () => ((s = (s * 1103515245 + 12345) >>> 0) / 4294967296); }

  // ---------------------------------------------------------------- thèmes de la semaine
  // Un thème oriente le choix des plats : s'il y en a plusieurs, la semaine les alterne (un soir chacun, à tour de rôle).
  const CUIS = (...c) => (r) => c.includes(r.cuisine);
  const THEMES = [
    { id: "france", label: "Cuisine française", test: CUIS("Français") },
    { id: "medit", label: "Italie et Méditerranée", test: CUIS("Italien", "Espagnol", "Grec") },
    { id: "asie", label: "Asie", test: CUIS("Indien", "Thaï", "Japonais", "Chinois", "Vietnamien", "Asiatique", "Coréen") },
    { id: "orient", label: "Orient et Maghreb", test: CUIS("Arabe", "Oriental", "Libanais", "Turc", "Africain") },
    { id: "ameriques", label: "Amériques", test: CUIS("Américain", "Mexicain") },
    { id: "reconfort", label: "Réconfort (mijotés, gratins)", test: (r) => /mijot|gratin|ragout|tajine|curry|chili|blanquette|bourguignon|pot au feu|lasagne|hachis|cassoulet|daube|navarin|couscous|risotto|pasulj|goulash|chorba|harira/.test(r.tN + " " + (r.keywords || "")) },
    { id: "famille", label: "Les enfants adorent", test: (r) => /pates|spaghetti|lasagne|hachis|gratin|pizza|burger|croque|mac|bolognaise|puree|quiche|nugget|poulet|riz cantonais|crepe/.test(r.tN) },
    { id: "vege", label: "Végétarien", test: (r) => dietOK(r, ["vege"]) },
    { id: "poisson", label: "Poisson", test: (r) => protOf(r) === "poisson" },
    { id: "leger", label: "Léger (moins de 500 kcal)", test: (r) => kcalOf(r) > 0 && kcalOf(r) <= 500 },
  ];
  const themeOf = (id) => THEMES.find((t) => t.id === id);
  function planWeek(recipes, o) {
    const n = o.n || 5, rand = rng(o.seed || Date.now());
    const pool = recipes.filter((r) => r.theme === "Salé" && /Plats|Soupes/.test(r.plat || "") && r.image && r.stops <= (o.maxStops || 5) &&
      (!o.maxMin || (r.minutes > 0 && r.minutes <= o.maxMin)) && !(o.exclude || []).includes(r.id) &&
      // un vrai repas : pas une fiche technique (« Cuisson des œufs durs », « Bouillon de… ») à 1 ou 2 ingrédients
      !/^(cuisson|faire|preparer|bouillon|fond|sauce|pate|base)\b/.test(r.tN) && (r.keywords || "").split(" ").filter((w) => w.length > 2).length >= 5 &&
      // un repas du soir qui nourrit : protéine ou féculent, pas un apéritif ni une entrée froide
      MAIN.test(r.kw) && !/craquelin|mousse|bagna|verrine|toast|tartinade|\bdip\b|chips|cracker|amuse|aperitif|smoothie|glace|sorbet|oeufs? (poches|durs|mollets|brouilles)/.test(r.tN));
    if (!pool.length) return { recipes: [], shared: [] };
    const chosen = (o.locked || []).map((id) => recipes.find((r) => r.id === id)).filter(Boolean);
    const have = new Map();   // ingrédient frais -> nombre de repas qui l'utilisent
    const add = (r) => { for (const t of tokens(r)) have.set(t, (have.get(t) || 0) + 1); };
    chosen.forEach(add);
    if (!chosen.length) { const firstPool = (o.themes || []).length ? pool.filter((r) => { const t = themeOf(o.themes[0]); return !t || t.test(r); }) : pool;
      const src = firstPool.length ? firstPool : pool; const first = src[Math.floor(rand() * src.length)]; chosen.push(first); add(first); }
    // thèmes : chaque soir est attribué à un thème, à tour de rôle ; un plat hors thème passe très loin derrière
    const th = (o.themes || []).map(themeOf).filter(Boolean);
    const fits = (r, i) => !th.length || th[i % th.length].test(r);
    while (chosen.length < n) {
      let best = null, bestS = -1e9;
      const slot = chosen.length;
      for (const r of pool) {
        if (chosen.includes(r)) continue;
        const tk = tokens(r); let shared = 0, fresh = 0;
        for (const t of tk) { fresh++; if (have.has(t)) shared++; }
        const p = protOf(r), sameP = chosen.filter((c) => protOf(c) === p).length, sameC = chosen.filter((c) => c.cuisine === r.cuisine).length;
        // partage des produits frais (moins de gaspillage) − nouveaux produits frais à acheter − répétition
        // un soir de semaine : les plats de plus d'une heure passent derrière (sauf si on a choisi « peu importe » ET rien d'autre)
        const long = r.minutes > 90 ? 6 : r.minutes > 60 ? 3 : 0;
        // saison et objectif nutrition (quand les calories sont connues)
        const se = seasonOf(r), seasonPts = se.ok ? 2 : se.out.length ? -2 : 0;
        if (o.kcalMax && kcalOf(r) && kcalOf(r) > o.kcalMax * 1.15) continue;
        const kcalPts = o.kcalMax ? (kcalOf(r) ? 1.5 : -1) : 0;
        const s = shared * 3 - (fresh - shared) * .8 - Math.max(0, sameP - 1) * 6 - Math.max(0, sameC - 2) * 3 - long + seasonPts + kcalPts + (r.stops <= 2 ? 1 : 0) + (r.favorite ? 2 : 0) + rand() * 2.5 + (th.length ? (fits(r, slot) ? 8 : th.some((t) => t.test(r)) ? 2 : -30) : 0);
        if (s > bestS) { bestS = s; best = r; }
      }
      if (!best) break;
      chosen.push(best); add(best);
    }
    const shared = [...have.entries()].filter(([, c]) => c > 1).map(([t]) => t);
    return { recipes: chosen, shared };
  }


  // ---------------------------------------------------------------- entrées et desserts de la semaine
  // kind : "entree" (entrées, soupes) ou "dessert" (desserts, gâteaux). Variés, de saison si possible, qui reprennent
  // des produits frais déjà achetés pour les plats ; un thème choisi est préféré (sans l'imposer : peu d'entrées par cuisine).
  function pickCourses(recipes, kind, n, o) {
    o = o || {};
    const rand = rng((o.seed || Date.now()) + (kind === "dessert" ? 7 : 3));
    const re = kind === "dessert" ? /^(Desserts|Gâteaux)$/ : /^(Entrées|Soupes)$/;
    const pool = recipes.filter((r) => re.test(r.plat || "") && (kind === "dessert" ? r.theme === "Sucré" : r.theme === "Salé") && r.image && r.stops <= 5 &&
      !(o.exclude || []).includes(r.id) && !/^(cuisson|faire|preparer|bouillon|fond|base)\b/.test(r.tN));
    if (!pool.length) return [];
    const have = new Set(); (o.mains || []).forEach((r) => tokens(r).forEach((t) => have.add(t)));
    const th = (o.themes || []).map(themeOf).filter(Boolean);
    const chosen = (o.keep || []).map((id) => recipes.find((r) => r.id === id)).filter(Boolean).slice(0, n);
    while (chosen.length < n) {
      let best = null, bestS = -1e9;
      for (const r of pool) {
        if (chosen.includes(r)) continue;
        let shared = 0; tokens(r).forEach((t) => { if (have.has(t)) shared++; });
        const se = seasonOf(r), sameC = chosen.filter((c) => c.cuisine === r.cuisine).length;
        const s = shared * 2 + (se.ok ? 2 : se.out.length ? -2 : 0) - sameC * 1.5 - (r.minutes > 60 ? 3 : 0) + (th.some((t) => t.test(r)) ? 3 : 0) + (r.favorite ? 2 : 0) + rand() * 3;
        if (s > bestS) { bestS = s; best = r; }
      }
      if (!best) break;
      chosen.push(best); tokens(best).forEach((t) => have.add(t));
    }
    return chosen;
  }

  // ---------------------------------------------------------------- liste de courses
  // fulls : fiches complètes ; people : nombre de personnes à servir
  function shoppingList(fulls, people) {
    const lines = new Map();
    for (const r of fulls) {
      const f = people && r.servings ? people / r.servings : 1;
      for (const g of r.ingredients || []) for (const it of g.items) {
        const rawName = it.orig || it.name;
        // ustensiles et accessoires : pas dans la liste de courses
        if (/plat a gratin|steamtop|soudeuse|sachet pour cuisson|bocaux|^moule|papier|film|glacons|^en plus|pour le moule|^eau$|^eau froide|^eau chaude|^eau tiede/.test(norm(rawName))) continue;
        const sp = split({ qty: it.qty, unit: it.unit, name: rawName }), e = entryOf(sp.name);
        const key = e ? e[1] : sp.name.replace(/\s*\(.*\)|,.*$/, "").trim().replace(/(\w{3,})[sx]$/, "$1");
        const b = toBase(qtyOf({ qty: it.qty, unit: sp.unit }), e);
        const L = lines.get(key) || { label: e ? e[1] : it.name, store: e ? e[2] : "Supermarché", aisle: e ? e[3] : "Autres", pantry: e ? !!e[7] : false, g: 0, ml: 0, u: 0, euros: 0, recipes: new Set(), entry: e };
        if (b) { L[b.kind === "g" ? "g" : b.kind === "ml" ? "ml" : "u"] += b.n * f; L.euros += costOf(b, e) * f; }
        L.recipes.add(r.title);
        lines.set(key, L);
      }
    }
    const T = (k, ...a) => (window.I18n ? window.I18n.t(k, ...a) : k);
    const TL = (x) => (window.I18n ? window.I18n.tl(x) : x);
    const loc = window.I18n ? window.I18n.locale() : "fr-FR";
    const dec = (s) => (window.I18n && window.I18n.lang() === "en" ? s : s.replace(".", ","));
    const qtyTxt = (L) => {
      const parts = [];
      if (L.g) parts.push(L.g >= 1000 ? T("{0} kg", dec(String(Math.round(L.g / 100) / 10))) : T("{0} g", Math.ceil(L.g / 10) * 10));
      if (L.ml) parts.push(L.ml >= 1000 ? T("{0} l", dec(String(Math.round(L.ml / 100) / 10))) : T("{0} ml", Math.ceil(L.ml / 10) * 10));
      if (L.u) {
        const cnt = Math.ceil(L.u - .05), nU = Math.ceil(L.u);
        parts.push(L.entry && L.entry[5] === "u" ? String(cnt) : T(nU > 1 ? "{0} pièces" : "{0} pièce", cnt));
      }
      return parts.join(" + ");
    };
    const all = [...lines.values()].map((L) => Object.assign(L, { qty: qtyTxt(L), recipes: [...L.recipes] }));
    const groups = new Map();
    for (const L of all) {
      const k = L.pantry ? "__pantry__" : L.store + "\t" + (L.aisle || "");
      let grp = groups.get(k);
      if (!grp) {
        const title = L.pantry ? T("Placard (vérifie avant d'acheter)") : TL(L.store) + (L.aisle ? " · " + TL(L.aisle) : "");
        grp = { key: k, isPantry: L.pantry, isSupermarket: L.store === "Supermarché", title, lines: [] };
        groups.set(k, grp);
      }
      grp.lines.push(L);
    }
    const order = (g) => g.isPantry ? 9 : g.isSupermarket ? 0 : 1;
    const sorted = [...groups.values()].sort((a, b) => order(a) - order(b) || a.title.localeCompare(b.title, loc));
    const total = all.filter((L) => !L.pantry).reduce((s, L) => s + L.euros, 0);
    return { groups: sorted.map((g) => ({ title: g.title, isPantry: g.isPantry, lines: g.lines.sort((a, b) => TL(a.label).localeCompare(TL(b.label), loc)) })), total };
  }

  window.Courses = { kcalOf, isBatchKcal, shopOf, recipeCost, euro, DIETS, dietOK, dietIssues, planWeek, pickCourses, THEMES, shoppingList, protOf, seasonOf, seasonalNow, MONTHS };
})();
