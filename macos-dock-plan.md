# Plan v2 — macOS : lanceur natif (Swift/WKWebView) comme au commit initial

> v1 (JVM non-headless + listeners AWT + Chrome piloté par CDP) abandonnée : voir §5. Décision de l'utilisateur :
> revenir au mécanisme du commit `a58c4ff`, qui « fonctionnait bien », mais **côté macOS seulement**.

## 1. Vue d'ensemble

**Comportement visé** : comme toute app macOS. Cmd+Tab ou clic sur l'icône « Agenda Copilot » du Dock → la fenêtre
Agenda revient au premier plan (aussi si minimisée), sans fenêtre Chrome parasite, sans doublon.

**Cause racine (établie le 3 déc.)** : le lanceur jpackage est un JVM headless qui ne s'enregistre jamais auprès de
LaunchServices ; le Chrome enfant (`DesktopLauncher.openWindow`) hérite de l'identité Dock et traite le clic avec son
comportement « reopen » (nouvelle fenêtre normale).

**Approche** : sur macOS, l'exécutable principal du `.app` redevient un processus Cocoa natif (Swift) qui possède
l'identité Dock, affiche l'UI dans une `NSWindow` + `WKWebView` (`http://localhost:8080`) et supervise le JVM embarqué
par jpackage. AppKit gère alors nativement clic Dock / Cmd+Tab / minimisation. Aucun Chrome sur macOS.

**Périmètre** : macOS uniquement. `package.ps1`, la branche non-macOS de `package.sh` et le code Windows de
`DesktopLauncher` restent inchangés. Aucune dépendance Maven/npm ajoutée.

**Hors périmètre** : Windows/Linux ; signature/notarisation développeur (signature ad hoc comme avant) ; réécrire
l'UI Vue (elle n'utilise déjà plus `confirm()`).

## 2. Ce que l'ancien lanceur (commit `a58c4ff`) apporte — prouvé par lecture du code et du binaire
- Source : `scripts/main.swift` (349 lignes), compilé par `build-macos-app.sh`
  (`swiftc -O -framework Cocoa -framework WebKit`), signé ad hoc (`codesign --force --deep -s -`).
  Récupérable avec `git show a58c4ff:scripts/main.swift`.
- `NSApp.setActivationPolicy(.regular)` + `NSWindow` (1260×880, titrée, miniaturisable, taille mémorisée via
  `setFrameAutosaveName`) + `WKWebView` ; page de chargement puis `localhost:8080` quand `/api/dashboard` répond.
- Menus FR (App, Édition, Présentation, Fenêtre : Cmd+M, Cmd+R) ; `applicationShouldTerminateAfterLastWindowClosed`
  = vrai ; arrêt du JVM (SIGTERM) à la fermeture.
- Aucune méthode « reopen » : le comportement Dock/Cmd+Tab est celui d'AppKit par défaut (déduit, non observé).

### Écarts à corriger par rapport à l'ancien code
- Il lançait `java -jar` via `java_home -v 21+` ; il doit utiliser le **runtime jpackage embarqué**
  (`Contents/runtime/Contents/Home/bin/java`) et les options de `Contents/app/Agenda Copilot.cfg`
  (`-Dspring.profiles.active=desktop`, `-Xmx512m`, jar `Contents/app/agenda-copilot.jar`).
- `cleanupPort8080()` tuait tout processus sur le port 8080 : à remplacer par l'arrêt du seul processus enfant.
- Pas d'instance unique : garder le test « backend déjà sain » avant de lancer un JVM.
- `WKUIDelegate` non implémenté (alert/confirm) : non nécessaire (UI sans `confirm()`), à vérifier pour `alert`/`prompt`.

## 3. Sous-tâches
> Une à la fois, validée par l'utilisateur avant la suivante. Chaque sous-tâche est exécutée par `start_subtask`
> qui lit ce fichier.

### 3.1 Récupérer et adapter le lanceur Swift — Status: `[x] done`
- **Intent** : ramener le code natif de `a58c4ff` dans le dépôt, adapté au runtime jpackage.
- **Expected Outcomes** : un fichier Swift unique sous `packaging/macos/` qui compile avec `swiftc`, lance le JVM
  embarqué avec les options du `.cfg`, affiche la fenêtre, gère la fermeture ; sans `java_home` ni kill par port.
- **Todo List** :
  1. `git show a58c4ff:scripts/main.swift` comme base ; intégrer uniquement ce qui sert (fenêtre, WebView, menus,
     lancement/arrêt du JVM, page de chargement/erreur).
  2. Remplacer la recherche Java par le runtime embarqué ; lire les `java-options` de `Agenda Copilot.cfg`.
  3. Arrêter uniquement le processus enfant (SIGTERM puis attente) ; garder la fermeture de la dernière fenêtre = quitter.
  4. Conserver le texte et les menus en français ; journaliser dans `~/.agenda-copilot/app.log`.
- **Relevant Context** : `a58c4ff:scripts/main.swift`, `a58c4ff:build-macos-app.sh`, `package.sh`, `dist/Agenda Copilot.app/Contents/app/Agenda Copilot.cfg`.
- **Résultat** : `packaging/macos/AgendaLauncher.swift` (compile sans warning). Test réel OK (app enregistrée
  `com.agenda.copilot` Foreground, JVM enfant lancé avec les options du `.cfg` + `-Dagenda.window=native`, port 8080
  répond, quitter l'app arrête le JVM en arrêt gracieux et libère le port).
- **⚠ Constat pour 3.2** : le runtime jpackage actuel n'a **pas** de `Contents/runtime/Contents/Home/bin/java`
  (jpackage passe `--strip-native-commands` à jlink par défaut). Le lanceur l'exige : en 3.2, ajouter à jpackage
  `--jlink-options "--strip-debug --no-man-pages --no-header-files"` (remplace les défauts, sans `--strip-native-commands`).
  Le test réel a été fait en copiant `bin/java` du JDK 25 dans une copie du bundle ; sans ça le lanceur affiche
  « Java embarqué introuvable ».

### 3.2 Intégrer à `package.sh` (branche Darwin) — Status: `[x] done`
- **Intent** : après `jpackage --type app-image`, remplacer l'exécutable principal par le lanceur Swift natif.
- **Expected Outcomes** : `dist/Agenda Copilot.app` dont `Contents/MacOS/Agenda Copilot` est le binaire Swift,
  signé ad hoc, avec l'icône et l'identifiant `com.agenda.copilot` ; `.dmg` produit comme avant ; Linux inchangé.
- **Todo List** :
  1. Compiler (`swiftc`) dans la branche Darwin ; vérifier la présence de l'outil et échouer avec un message clair.
  2. Remplacer l'exécutable généré par jpackage ; recoder (`codesign --force --deep -s -`) avant le `.dmg`.
  3. Mettre à jour `.github/workflows/package.yml` seulement si un outil manque sur `macos-latest`.
- **Relevant Context** : `package.sh` l.50-54, `.github/workflows/package.yml`.
- **Résultat** : `package.sh` (branche Darwin) : `--jlink-options "--strip-debug --no-man-pages --no-header-files"`,
  vérification de `swiftc` (message FR, exit 1), compilation (`-O -framework Cocoa -framework WebKit`) vers
  `Contents/MacOS/<CFBundleExecutable>` (lu via `plutil`), `codesign --force --deep -s -` avant le `.dmg`.
  Workflow inchangé (swiftc fourni par Xcode CLT sur `macos-latest`, non vérifié sur le runner). Vérifié le 3 déc. :
  `./package.sh` OK (tests inclus), exécutable = Mach-O arm64 Swift, `codesign --verify --deep --strict` OK,
  `runtime/Contents/Home/bin/java` présent et fonctionnel, `.dmg` créé, app lancée (`com.agenda.copilot` Foreground,
  `/api/dashboard` = 200), quitter via osascript arrête le JVM et libère le port 8080. Aucune erreur « Gestion des apps ».

### 3.3 Adapter `DesktopLauncher` (macOS seulement) — Status: `[x] done`
- **Intent** : éviter qu'il ouvre aussi Chrome quand le lanceur natif possède déjà la fenêtre.
- **Expected Outcomes** : sur macOS packagé, plus de Chrome ; Ollama est toujours démarré au besoin ; Windows et
  exécution hors-bundle (dev, `start.sh`) inchangés ; fermer la fenêtre arrête toujours le JVM.
- **Todo List** :
  1. Détecter que le lanceur natif est actif (propriété système passée par le lanceur Swift, p. ex. `agenda.window=native`) et sauter `openWindow`.
  2. Revoir `focusRunningInstance` : une seconde ouverture doit juste ramener la fenêtre existante (le lanceur natif gère l'instance unique via AppKit).
  3. Garder le code Windows/Linux strictement identique.
- **Relevant Context** : `DesktopLauncher` (l.40-66, `openWindow` l.70), `AgendaApplication.main`, `application-desktop.yml`.
- **Résultat** : `DesktopLauncher` seul modifié (+13 lignes, aucune supprimée) : méthode privée `nativeWindow()`
  (`agenda.window=native`). `onApplicationEvent` : Ollama démarré comme avant puis retour anticipé → ni `openWindow`/`browse`,
  ni hook `onExit` donc plus de log « Fenêtre fermée » ; l'arrêt vient du SIGTERM du lanceur Swift (arrêt gracieux Spring).
  `focusRunningInstance` : si une instance répond et mode natif → log + `return true` (le JVM quitte, pas de Chrome).
  `AgendaApplication` inchangé. Sans la propriété (Windows/Linux/dev/`start.sh`) : chemins identiques. `./mvnw -B -q test`
  (JDK 25) : 53 tests, 0 échec ; aucun test ajouté (méthode privée dépendant d'une propriété système/réseau).
  **Second JVM vu dans `app.log`** (PID 93077, 10:11:39, ~4 s après l'arrêt du premier, jar de `/Applications`) : démarré
  par le lanceur jpackage de l'**ancien** build (relance par LaunchServices), pas par `DesktopLauncher` qui ne lance jamais
  de JVM ; il s'est arrêté 1 s plus tard car son Chrome enfant s'est terminé. Plus possible avec le lanceur Swift
  (aucun JVM sans passer par lui, et en mode natif plus de Chrome ni d'arrêt sur sortie de fenêtre). Non revérifié
  sur un `.app` reconstruit (package.sh non relancé) : à confirmer en 3.4.

### 3.4 Vérification manuelle et documentation — Status: `[~] vérifié en ligne de commande ; validation Dock/Cmd+Tab réel à faire par l'utilisateur`
- **Intent** : valider le comportement réel et garder la doc fidèle.
- **Expected Outcomes** : `./mvnw test` vert ; scénario réel OK ; ARCHITECTURE.md §9 et README (l.51-52) à jour.
- **Todo List** :
  1. `./package.sh`, ouvrir le `.app` : Dock = « Agenda Copilot » ; `lsappinfo` montre `com.agenda.copilot`.
  2. Scénarios : Cmd+Tab, clic Dock, fenêtre minimisée, autre Space, plein écran, fermeture (le JVM s'arrête, port 8080 libéré), relance quand l'app tourne déjà.
  3. Mettre à jour ARCHITECTURE.md §9 (lanceur natif macOS) et README ; supprimer ce plan une fois livré.
- **Résultat (3 déc., JDK 25, port 8080 libre et aucune app Agenda lancée au départ)** :
  - **Vérifié** : `./package.sh` OK ; le jar du `.app` contient le `DesktopLauncher` modifié (`agenda.window`) ; exécutable =
    Mach-O arm64 ; `lsappinfo` : `com.agenda.copilot` Foreground ; `/api/dashboard` = 200 (~4-7 s) ; **aucun** Chrome avec
    `--user-data-dir=…/.agenda-copilot/window` (le Chrome personnel de l'utilisateur tourne, non touché) ; un seul JVM
    (`Contents/runtime/.../bin/java … -Dagenda.window=native`, enfant du lanceur) ; **0 nouvelle ligne « Fenêtre fermée »** dans
    `app.log` ; `osascript … activate`, puis `open "<chemin du .app>"` deux fois (même événement reopen qu'un clic Dock) :
    toujours 1 processus app, 1 JVM, 1 fenêtre principale visible (CGWindowList, pid du lanceur) et aucune fenêtre Chrome
    ajoutée (une fenêtre 500×500 hors écran du même pid existe dès le lancement : auxiliaire AppKit, non investiguée) ;
    quitter via `osascript … quit` → JVM arrêté (arrêt gracieux Tomcat/Spring), port 8080 libre, aucun processus résiduel ;
    `./mvnw -B -q test` : 53 tests, 0 échec. Doc mise à jour (ARCHITECTURE.md §9 + tableau, README étape 3).
  - **Non vérifié (à valider par l'utilisateur avec un vrai clic Dock / Cmd+Tab)** : (a) clic Dock et Cmd+Tab ramènent
    la fenêtre au premier plan ; (b) fenêtre **minimisée** puis clic Dock → désminimisée (Accessibilité refusée à `osascript`/System
    Events : impossible de minimiser en ligne de commande ; le lanceur n'implémente pas `applicationShouldHandleReopen`, donc
    c'est le défaut AppKit, non observé) ; (c) autre Space, plein écran ; (d) fermer la fenêtre avec le bouton rouge arrête
    le JVM et libère le port (testé seulement via Quitter) ; (e) une seule icône dans le Dock.
  - **⚠ Constat — bundle en double** : `~/Applications/Agenda Copilot.app` (ancien build, exécutable `AgendaCopilot`) a le **même
    identifiant `com.agenda.copilot`**. `open -b com.agenda.copilot` (et `tell application id …`) peut donc lancer cet ancien
    `.app` : lors du test, il a démarré une 2ᵉ instance et le JVM du nouvel `.app` a reçu un SIGTERM (le lanceur Swift est
    resté ouvert, fenêtre sans backend ; l'ancien lanceur tue ce qui écoute sur 8080). Arrêté proprement ensuite. À faire par
    l'utilisateur : supprimer/remplacer `~/Applications/Agenda Copilot.app` par le nouveau `.app` avant de tester le Dock.
  - **Constat mineur (non corrigé)** : si le JVM meurt alors que le lanceur Swift tourne, la fenêtre reste ouverte sans backend.

## 4. Questions ouvertes
- Dock : une seule icône attendue (plus de Chrome) — à constater en 3.4.
- Signature ad hoc : Gatekeeper bloque un `.dmg` téléchargé (comme avant, hors périmètre).
- Architecture : `swiftc` produit un binaire arm64 seulement si lancé sur Apple Silicon ; décider si on vise aussi Intel (`-target`).

## 5. Historique — v1 abandonnée (mesures du 3 déc., conservées pour mémoire)
- JVM non-headless : `Desktop.getDesktop()` suffit à s'enregistrer ; `APP_EVENT_REOPENED` et `APP_EVENT_FOREGROUND`
  supportés ; mais Chrome reste une app séparée (probablement deux icônes Dock).
- Pour ramener la fenêtre Chrome : relancer `chrome --app` → doublon ; activation par pid → ne désminimise pas ;
  seul le CDP (`--remote-debugging-port`) désminimisait. Port de débogage ouvert : écarté.
