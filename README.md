<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHJobs

*Métiers (/jobs) : jobs journaliers, niveaux, exp et points de métier à dépenser en boutique.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Métiers (/jobs) : jobs journaliers, niveaux, exp et points de métier à dépenser en boutique.

Les achats et reventes de la boutique sont écrits dans le fichier `boutique` de SHLogs (`plugins/SHLogs/SHJobs/`), les niveaux gagnés dans le fichier `niveaux`.

Les données des joueurs (points, niveaux, quêtes du jour) sont écrites en base au fil du jeu : les joueurs modifiés toutes les `general.save_interval_seconds` (60 s) en une seule fois, un achat, une revente ou une commande de points tout de suite, un joueur à son départ et tout le monde à l'arrêt. Un arrêt brutal du serveur ne fait perdre que les dernières secondes. Un joueur dont la lecture échoue (base injoignable) est prévenu et ses données en base restent intactes : `/jobs` ou sa prochaine connexion relance la lecture. Les actions des joueurs arrivent sur plusieurs fils à la fois (régions de DivineMC) : chaque joueur a son verrou, la fin d'une quête paie l'XP, les points et le bonus des quêtes du jour sous ce verrou, une seule fois.

Utilisé sur : **Opale**.

## Quêtes du jour

- Tirage par joueur (`general.per_player_draw: true`, défaut) : chaque joueur tire ses propres quêtes du jour, `general.quests_per_job` par métier (3 par défaut, 5 au plus), selon `selection_weight`, toutes différentes. Chaque quête tirée passe par sa chaîne de remplacement (`requirement`) ; une quête dont toute la chaîne est déjà prise est écartée et le tirage recommence. Un métier peut en avoir moins s'il ne reste plus de quête possible (la config d'Opale a 5 versions débutant ou plus par métier, la pêche n'en a pas besoin).
- L'une après l'autre (`general.sequential_quests: true`, défaut) : seule la quête en cours d'un métier (la première pas finie) avance ; à sa fin, la suivante s'ouvre et le joueur la voit dans le chat (`jobs.next_quest_open`). `false` = toutes avancent en même temps.
- `/jobs` montre un item par métier (`daily_job_1` à `daily_job_6` de `menus.yml`, case = métier) : la quête en cours (objectifs, gains, palier), puis l'état des quêtes du jour (terminée, en cours avec son %, verrouillée : le contenu des suivantes reste caché) et le changement du jour. Textes dans `main_jobs_menu.quest_item`.
- Changement (`general.quest_changes_per_job`, 1 par défaut) : un clic sur l'item d'un métier change sa quête en cours, commencée ou non, une fois par métier et par jour ; la progression faite est perdue. Au-delà de `general.quest_change_warning_percent` (30 %), une fenêtre native demande confirmation (`jobs.quest_change_dialog.*`, joueur aveuglé pendant la fenêtre, `general.blind_during_dialogs`) ; client plus ancien que `general.dialog_min_protocol` (771 = 1.21.6, lu par ViaVersion) ou `general.quest_change_dialog: false` : avertissement dans le chat et 2e clic dans les 15 secondes (un double clic ne confirme pas). La nouvelle quête est tirée parmi celles que le joueur n'a pas.
- Passage depuis la rotation commune ou hausse de `quests_per_job` : les quêtes du jour déjà données restent (progression comprise) et les métiers sont complétés à la connexion ou au `/shjobs reload`. Une baisse retire les quêtes de trop pas commencées.
- Rotation commune (`general.per_player_draw: false`) : chaque jour, une quête par métier pour tout le serveur (case 1 Bûcheron, 2 Mineur, 3 Agriculteur, 4 Chasseur, 5 Artisan, 6 Pêcheur), tirée selon `selection_weight` parmi les quêtes du métier (`general.one_job_per_type`).
- Paliers (`general.level_tiers`) : à partir d'un niveau dans le métier, les objectifs et l'XP de la quête sont multipliés, les points ne changent pas. Le palier est fixé à l'attribution de la quête et affiché dans le menu (`daily_job_tier_lore` de `menus.yml`).
- `general.level_tiers_ignored_jobs` : métiers dont les quêtes ne suivent jamais les paliers (par défaut la pêche, qu'on ne fait pas plus vite à un plus haut niveau). Une quête déjà attribuée de ces métiers revient à x1 au chargement du joueur ou au `/shjobs reload`.
- Totaux modifiés dans `config.yml` : `/shjobs reload` les applique aux quêtes en cours des joueurs connectés, les autres les prennent à leur connexion. Une quête dont chaque objectif a déjà atteint son nouveau total se termine et paie tout de suite.
- XP des niveaux : `experience.default_xp_formula` (XP de chaque étape), `experience.default_exp_per_level` (étapes précises pour tous les métiers, ex. `2: 50`), `experience.jobs.<métier>.exp_per_level` (un seul métier). Une étape baissée donne au joueur, à sa connexion ou au `/shjobs reload`, les niveaux que son XP permet déjà.
- Quêtes à condition (`requirement` : `condition` + `fallback`) : la rotation reste la même pour tous, mais un joueur qui ne remplit pas la condition (ex. `%superior_island_level_int% >= 1500` pour le granite du générateur niveau 3) reçoit la quête `fallback` dans cette case. Une quête pas encore commencée suit la condition à chaque connexion et `/shjobs reload` ; commencée, elle reste. Rien n'est dit au joueur. Le remplacement peut lui-même avoir une condition (chaîne de 5 au plus), et `selection_weight: 0` fait une quête qui ne sort jamais au tirage, seulement en remplacement : c'est ainsi que sont faites les versions débutant (condition `%shjobs_player_level_<métier>% >= 5`).
- Rotation : le jour de rotation est vérifié toutes les 10 s, la rotation part à l'heure de `general.daily_reset_time` et jamais deux fois le même jour, redémarrage compris.
- Chaque quête du jour note le jour de sa rotation. Un joueur absent à minuit reçoit les nouvelles quêtes à sa connexion, même quand une quête ressort le lendemain avec le même identifiant.
- Un bloc posé par un joueur ne fait pas avancer un objectif de casse quand il le recasse (`general.placed_blocks_count: false`). La position est gardée dans les données du chunk, suit les pistons et survit aux redémarrages. Les blocs de `/place` sont retenus pareil si SHWorldEditJoueur les annonce (`settings.annoncer-blocs-poses: true` dans son `config.yml`) ; un bloc retiré par `/cut`, un remplacement ou `[Défaire]` est oublié.
- Progression pendant le travail (`general.progress_actionbar`) : quand un objectif passe 25, 50 puis 75 % de son total, le joueur voit une barre d'action brève (`jobs.progress_actionbar` de `messages.yml`, ex. « Pêcheur · Pêcher Morues 30/40 »). Une seule fois par seuil et par objectif, jamais à chaque action, rien à 100 % ni pour un objectif de moins de `min_amount` unités (4). Seuils réglables, `enabled: false` coupe tout. Le calcul compare la progression avant et après l'action, sans tâche ni accès à la base.
- Fin d'une quête : une seule ligne de titre (`jobs.job_completed`, « « SH » Métier Pêcheur • quête du jour Pêche Morue terminée (3/6 aujourd'hui) », compte des quêtes du jour terminées, tous métiers), puis les lignes de gain (`rewards.exp_gained`, `points_gained`, `level_up`). Une quête à plusieurs objectifs annonce chaque objectif atteint tant qu'il en reste à finir (`jobs.objective_completed`, `objective_completed_one_left`) ; le dernier ne dit rien de plus que la fin de quête.
- Les actions d'un même joueur peuvent arriver sur plusieurs fils de région (DivineMC) : l'ajout à un objectif est atomique et une quête ne se termine (message et récompenses) qu'une fois.
- Types d'objectif : `BREAK`, `PLACE`, `STRIP` (tout bois du jeu, hache en main ou en seconde main), `CRAFT`, `SMELT`, `FISH`, `KILL` (avec `projectile: true` pour les tirs à l'arc, à l'arbalète ou au trident ; une pile WildStacker tuée d'un coup compte chacune de ses créatures), `BREW` (potion comptée à la fin de l'infusion, pour le dernier joueur à avoir cliqué dans l'alambic), `SMITH` (garniture `TRIM` ou netherite `UPGRADE`), `HARVEST` (cueillette au clic droit), `WALK` (blocs parcourus à l'horizontale). Le détail est en tête de `job_templates` dans `config.yml`.

`CRAFT`, `SMITH` et `SMELT` comptent ce qui sort vraiment de la case de résultat : clic, Maj+clic, touches 1 à 9, F et jet de l'objet. Un clic qui ne sort rien (inventaire plein, touche Q avec un objet au curseur) ne compte pas, et un objet sorti d'un four n'est compté qu'une fois, même avec plusieurs clics dans le même tick ou deux joueurs sur le même four.

## Fiche d'un métier, où trouver, métier de la semaine

- Sous le titre de chaque métier, `/jobs` dit le niveau, le nombre de quêtes avant le suivant et ce que débloque le prochain niveau qui débloque quelque chose (articles de la boutique, quêtes complètes, palier, récompense de palier). Textes et `unlocks_shown` dans `main_jobs_menu.quest_item` de `menus.yml`.
- La quête en cours dit où trouver sa ressource : une phrase par type d'objectif et ressource dans `sources.yml`. Ce fichier n'est jamais complété tout seul.
- Métier de la semaine (`general.featured_job`) : ses quêtes rapportent `points_multiplier` fois plus de JobsPoints (le bonus des quêtes du jour ne change pas). Il passe seul au suivant de `order` tous les 7 jours à l'heure de `first_change` (heure de `timezone`), pareil pour tous. Étoile, reflet et ligne dans `/jobs`, `%shjobs_featured_job%` pour le reste.
- Un métier fini pour aujourd'hui se voile de blanc (`completed_veil` de `menus.yml`), comme un article de la boutique que le joueur ne peut ni acheter ni revendre (`closed_veil`). Le reflet ne dit plus qu'une chose : le métier de la semaine.

## Niveaux de métier

- `%shjobs_player_level_<métier>%` répond pour tout joueur, connecté ou non : un joueur chargé donne le niveau de ses données, les autres celui d'une table en mémoire des niveaux de tous les joueurs (un joueur jamais venu : 1). D'autres plugins peuvent ainsi lire le niveau des membres hors ligne d'une île, depuis n'importe quel fil.
- La table est lue en base au démarrage, en une requête sur le fil de la base (SQLite ou MySQL), avant toute autre lecture ; pendant cette lecture (quelques dizaines de ms), un joueur hors ligne pas encore lu donne `papi.job_not_loaded` (« Chargement... »). Elle est ensuite tenue à jour à chaque changement de niveau (quête finie, `/shjobs exp` et `/shjobs level`, connecté ou non, niveaux rendus par l'XP déjà gagnée au chargement d'un joueur ou au `/shjobs reload`) et à chaque écriture d'un joueur en base. Un `/shjobs reload` qui change de base la relit. Une lecture qui échoue (base injoignable) est relancée seule toutes les `general.level_table_retry_seconds` (30 s, 5 au moins) jusqu'à ce qu'elle réussisse, avec un avertissement dans la console à chaque échec (la pile seulement au premier).
- Une valeur par joueur et par métier : environ 110 octets par joueur.
- Les autres placeholders du joueur demandent toujours ses données chargées (joueur connecté).

## Récompenses de palier

- Section `level_rewards` de `config.yml`, vide par défaut (exemple commenté au-dessus) : par métier puis par niveau, un `message` (lignes à codes &, placeholders acceptés), un `click_command` facultatif (commande lancée par le joueur quand il clique sur une ligne du message), un `hover_text` facultatif (texte au survol) et des `commands` console facultatives. Variables : `%player%`, `%job%` (id du métier), `%job_name%` (nom du métier, sans couleur dans les commandes), `%level%`.
- Donnée une seule fois, au moment où le joueur atteint le niveau : à la fin d'une quête (après les lignes de gain et le niveau atteint, avant l'annonce de la quête suivante) ou par `/shjobs exp` et `/shjobs level` sur un joueur connecté. Plusieurs niveaux passés d'un coup donnent chaque palier franchi, du plus bas au plus haut.
- Pas rétroactive : rien pour un niveau atteint avant l'ajout de la récompense, ni pour un joueur hors ligne, ni pour les niveaux rendus par l'XP déjà gagnée (étape d'XP baissée). Un niveau ne baisse que par commande d'administration : le repasser redonne la récompense.
- `/shjobs reload` relit la section ; une entrée mal écrite (métier inconnu, niveau sous 2 ou au-dessus du niveau maximum, ni message ni commande) est signalée dans la console.

## Boutique

- Boutique par métier : `shop_menu` de `menus.yml` montre un item `JOB_SHOP_<MÉTIER>` par métier (niveau du joueur, articles débloqués, niveau du prochain article) ; un clic ouvre `shop_job_menu`, tous les articles du métier (`required_job_type`) triés par niveau demandé puis par prix, dans `article_slots`. Un article pas encore débloqué reste visible avec le niveau qu'il demande. Clic gauche : acheter (Shift : plusieurs), clic droit : revendre (Shift : tout).
- Un `shop_menu` avec `SHOP_ITEM_1` à `SHOP_ITEM_6` montre à la place la rotation des 6 articles du jour. Un clic achète l'article affiché, ou rafraîchit le menu si la rotation vient de le retirer.
- Un article dont une commande n'existe pas (plugin arrêté) est refusé avant de prendre les points. Si une commande échoue pendant l'achat, les points de ce qui manque sont rendus et la console dit laquelle ; la limite du jour reste entamée.
- Plafonds du jour, tous articles confondus : `general.max_purchases_per_day` (6) et `general.max_sales_per_day` (4), 0 = aucun, en plus des limites par article (`default_purchase_limit_per_day`, `default_sell_limit_per_day`, `purchase_limit_per_day`, `sell_limit_per_day`). Remis à zéro à la rotation, gardés dans `daily_limits.yml`.

## Objets de la boutique (`custom_items.yml`)

Objets de référence de la boutique : la revente (`sell_item_id` d'un article de `config.yml`) reprend un objet du sac qui leur correspond, et `/shjobs customitem save|list|give` les gère.

- Format : celui que Paper écrit lui-même pour un objet en YAML (`schema_version: 1`) : `DataVersion`, `id`, `count` et chaque composant en SNBT (nom, lore, enchantements, `custom_data`…). Paper relit l'objet par son DataFixer depuis la `DataVersion` notée : il passe seul les versions suivantes du jeu, et le fichier reste lisible et modifiable à la main.
- `/shjobs customitem save` relit le fichier (ce qui y a été écrit à la main est gardé), puis n'écrit que si chaque objet se relit identique ; sinon la console dit lequel. Le fichier est remplacé d'un coup, sans copie laissée à côté.
- Reconnaissance d'un objet du sac : même type d'objet, puis, quand la référence porte des données persistantes de son plugin d'origine (la marque d'une clé, d'un coffre amélioré, d'un bon, d'un livre d'enchantement, d'une ancre), ces données seules : le nom, le lore et les enchantements appartiennent à ce plugin et peuvent changer sans casser la revente. Une marque différente (deux clés d'un même type d'objet) ne passe pas. Une référence sans marque (objet du jeu, ou objet d'avant les marques) est reconnue par son nom, son lore tels qu'affichés et ses enchantements.
- Quand un plugin change l'objet qu'il donne, l'objet des joueurs se convertit seul ; la référence se refait avec `/shjobs customitem save <id>` en tenant l'objet neuf (un objet donné par son plugin, en survie), puis `/shjobs reload`.

## Dépendances

- Obligatoires : `PlaceholderAPI`
- Optionnelles : `SHLogs` (journal de la boutique et des niveaux, sinon écrits dans la console), `SHSkins` (têtes des joueurs avec leur skin, sinon têtes sans texture : Steve ou Alex), `WildStacker` (objectif `KILL` : une pile tuée d'un coup compte chacune de ses créatures, sinon chaque mort vaut 1), `SHWorldEditJoueur` (blocs posés par `/place` et retirés par `/cut`)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/jobs` | `/job` (ajouté par le serveur) | Ouvre le menu des métiers. | `shjobs.use` |
| `/jobs shop` | | Ouvre la boutique des métiers. | `shjobs.shop` |
| `/shjobs` | `/shjobsadmin`, `/sja` | Administration. Sans droit d'administration, se comporte comme `/jobs`. | voir ci-dessous |

Sous-commandes de `/shjobs`, utilisables aussi en console sauf `customitem save` :

| Sous-commande | Description | Permission |
|---|---|---|
| `reload` | Recharge `config.yml` (récompenses de palier comprises), `messages.yml`, `menus.yml`, `sources.yml` et `custom_items.yml` ; un fichier illisible annule le rechargement, avec son nom et la ligne en cause. | `shjobs.admin.reload` |
| `list [jobs\|shop]` | Rotation du jour et temps avant la suivante ; avec `jobs` ou `shop`, tous les ids. | `shjobs.admin.list` |
| `exp <give\|remove\|set> <joueur> <métier> <montant>` | Gère l'XP de métier ; un joueur connecté qui franchit un palier de `level_rewards` reçoit sa récompense. | `shjobs.admin.exp.give`, `.remove`, `.set` |
| `level set <joueur> <métier> <niveau>` | Définit le niveau de métier (même règle de palier). | `shjobs.admin.level.set` |
| `points <give\|remove\|set> <joueur> <montant>` | Gère les points de métier ; `give` annonce le gain au joueur connecté (`admin.points.give.received`). | `shjobs.admin.points.give`, `.remove`, `.set` |
| `playerinfo <joueur>` (`info`) | Affiche les niveaux, l'XP, les points et les quêtes du jour d'un joueur. | `shjobs.admin.playerinfo` |
| `job change <slot 1-6> [id_job]` | Change un job journalier de la rotation commune (refusé en tirage par joueur : `resetdaily <joueur>`). | `shjobs.admin.job.change` |
| `shopitem change <slot 1-6> [id_article]` | Change un article de la boutique du jour. | `shjobs.admin.shop.changeitem` |
| `resetdaily [joueur]` | Sans joueur : force la rotation des jobs et de la boutique pour tous. Avec un joueur (pseudo ou UUID) : refait à neuf ses seules quêtes du jour, tout de suite s'il est connecté, à sa connexion sinon. Les achats et reventes du jour restent comptés dans les deux cas (`resetlimits`). | `shjobs.admin.resetdaily` |
| `replacequest <joueur> <quête>` | Remplace une seule quête du jour pas finie d'un joueur connecté (complétion sur ses quêtes) ; les autres et leur progression restent, le changement du jour du joueur n'est pas consommé. Journalisé dans la console. | `shjobs.admin.replacequest` |
| `resetlimits <joueur> [id_article]` | Remet à zéro les limites d'achat et de revente du jour d'un joueur, pour tous les articles ou pour un seul. | `shjobs.admin.resetlimits` |
| `customitem save <id>` | Enregistre l'objet en main dans `custom_items.yml`. | `shjobs.admin.customitem` et `.customitem.save` |
| `customitem list` | Liste les objets enregistrés. | `shjobs.admin.customitem` et `.customitem.list` |
| `customitem give <id> [joueur]` | Donne une copie d'un objet enregistré. | `shjobs.admin.customitem` et `.customitem.give` |

Les pseudos tapés sont reconnus sans tenir compte des majuscules (joueur connecté, ou déjà venu).

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shjobs.use` | Ouvrir le menu des métiers (`/jobs`). | `true` |
| `shjobs.shop` | Ouvrir la boutique avec `/jobs shop`. | `op` |
| `shjobs.admin` | Toute l'administration (parent de toutes les permissions `shjobs.admin.*`). | `op` |
| `shjobs.admin.reload` | `/shjobs reload`. | `op` |
| `shjobs.admin.list` | `/shjobs list`. | `op` |
| `shjobs.admin.exp.give` | `/shjobs exp give`. | `op` |
| `shjobs.admin.exp.remove` | `/shjobs exp remove`. | `op` |
| `shjobs.admin.exp.set` | `/shjobs exp set`. | `op` |
| `shjobs.admin.level.set` | `/shjobs level set`. | `op` |
| `shjobs.admin.points.give` | `/shjobs points give`. | `op` |
| `shjobs.admin.points.remove` | `/shjobs points remove`. | `op` |
| `shjobs.admin.points.set` | `/shjobs points set`. | `op` |
| `shjobs.admin.playerinfo` | `/shjobs playerinfo`. | `op` |
| `shjobs.admin.job.change` | `/shjobs job change`. | `op` |
| `shjobs.admin.shop.changeitem` | `/shjobs shopitem change`. | `op` |
| `shjobs.admin.resetdaily` | `/shjobs resetdaily`. | `op` |
| `shjobs.admin.replacequest` | `/shjobs replacequest`. | `op` |
| `shjobs.admin.resetlimits` | `/shjobs resetlimits`. | `op` |
| `shjobs.admin.customitem` | Entrée de `/shjobs customitem` (chaque action a sa permission). | `op` |
| `shjobs.admin.customitem.save` | `/shjobs customitem save`. | `op` |
| `shjobs.admin.customitem.list` | `/shjobs customitem list`. | `op` |
| `shjobs.admin.customitem.give` | `/shjobs customitem give`. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHJobs/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/custom_items.yml">custom_items.yml</a>
├── <a href="src/main/resources/menus.yml">menus.yml</a>
├── <a href="src/main/resources/sources.yml">sources.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

SHSkins doit être installé dans le dépôt Maven local (`mvn install` dans `SHSkins-Velocity`).

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
