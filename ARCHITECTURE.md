# ARCHITECTURE.md — Agenda Copilot

> Document de référence pour tout agent/développeur qui reprend le projet dans une nouvelle conversation.
> Il décrit l'état **réel** du code. À mettre à jour dans le même commit que tout changement d'architecture.

## 1. Vue d'ensemble

Agenda Copilot est un « Chief of Staff » local : l'utilisateur saisit des notes en langage naturel, un LLM local
(Ollama) réévalue l'ensemble des sujets, met à jour leur synthèse/état et propose la **Prochaine Meilleure Action**.
Tout tourne en local (aucun service cloud) et est livré sous forme d'une application macOS (`Agenda Copilot.app`)
qui embarque le backend Spring Boot et le frontend Vue compilé.

## 2. Stack technique

| Couche | Technologie |
|---|---|
| Backend | Java 21, Spring Boot 3.3.5 (web, data-jpa, validation), Lombok |
| Persistance | SQLite (`org.xerial:sqlite-jdbc` 3.46.1.3) + `hibernate-community-dialects` 6.5.3 (`SQLiteDialect`), `ddl-auto: update` |
| LLM | Ollama local, appelé en REST (`/api/generate`, `format: json`) via `OllamaClient` (`RestClient`) |
| Frontend | Vue 3 (Composition API, `<script setup>`), Vite 6, Tailwind CSS 3, `lucide-vue-next` |
| App macOS | Lanceur Swift/WebKit (`scripts/main.swift`) qui démarre `app.jar` (java -jar) et affiche `http://localhost:8080` |
| Tests | JUnit 5, Spring Boot Test (`@SpringBootTest`, MockMvc), Mockito (`@MockBean OllamaClient`), AssertJ |

Langue : UI, prompts, logs et messages utilisateur sont en **français**. Garder cette convention.

## 3. Structure des répertoires

```
Agenda/
├── ARCHITECTURE.md / README.md / agenda-copilot-plan.md
├── start.sh                    # Dev : backend (mvn spring-boot:run) + Vite (5173)
├── build-macos-app.sh          # Build complet → "Agenda Copilot.app" (+ copie dans ~/Applications)
├── scripts/                    # main.swift (lanceur), generate_icon.swift, etc.
├── backend/
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/agenda/
│       │   ├── AgendaApplication.java
│       │   ├── client/OllamaClient.java            # Appel HTTP Ollama (résolution du modèle via /api/tags)
│       │   ├── config/
│       │   │   ├── AppModeHolder.java              # Mode courant en mémoire (PRODUCTION par défaut)
│       │   │   ├── DataSourceConfig.java           # DataSource @Primary de routage (2 bases SQLite)
│       │   │   ├── RoutingDataSource.java          # AbstractRoutingDataSource lisant AppModeHolder
│       │   │   ├── CorsConfig.java
│       │   │   └── OllamaProperties.java           # prefix agenda.ollama.*
│       │   ├── controller/
│       │   │   ├── AgendaController.java           # /api/dashboard, /api/signals, /api/topics/**
│       │   │   └── SettingsController.java         # /api/settings/**
│       │   ├── dto/                                # DTO (Lombok @Data/@Builder)
│       │   ├── model/                              # Entités JPA + enums (AppMode, TopicState, EffortEstimate)
│       │   ├── repository/                         # Spring Data JPA
│       │   └── service/
│       │       ├── DecisionEngineService.java      # Pipeline signal → LLM → mise à jour des sujets
│       │       ├── AgendaDashboardService.java     # Lecture du dashboard + actions sur les sujets
│       │       └── SettingsService.java            # Mode, reset sandbox, données de démo
│       ├── main/resources/application.yml
│       ├── main/resources/static/                  # Sortie du build Vite (générée, ne pas éditer)
│       └── test/                                   # Tests + resources/application.properties (bases de test)
└── frontend/
    ├── vite.config.js           # outDir = ../backend/src/main/resources/static ; proxy /api → :8080
    └── src/
        ├── App.vue              # État global, en-tête sobre (menu ⋯ : thème, mode test), appels API
        └── components/          # AdvisoryHero, BrainDumpInput, ActionableList, WaitingList,
                                 # ProjectDirectory, ProjectDetailDrawer
```

## 4. Modèle de données (SQLite)

- `TopicItem` (`topic_items`) : `title`, `currentSummary`, `state` (`ACTIONABLE | WAITING_ON_OTHER | SNOOZED | DONE`),
  `waitingOn`, `wakeUpAt`, `estimatedEffort` (`QUICK_WIN | DEEP_WORK | UNKNOWN`), `contextData` (JSON libre), `createdAt`, `updatedAt`.
- `SignalLog` (`signal_logs`) : historique immuable des notes brutes (`topicId`, `rawContent`, `createdAt`).
- `AdvisoryState` (`advisory_states`) : dernière recommandation globale (`recommendationText`, `suggestedTopicId`, `reasoning`, `computedAt`).

Pas de clés étrangères : `SignalLog.topicId` / `AdvisoryState.suggestedTopicId` sont de simples `Long`.

## 5. Modes PRODUCTION / TEST_SANDBOX (isolation des bases)

| Mode | Fichier SQLite | Rôle |
|---|---|---|
| `PRODUCTION` (défaut à chaque démarrage) | `~/.agenda-copilot/agenda.db` (override : `AGENDA_DB_PATH`) | Données réelles de l'utilisateur |
| `TEST_SANDBOX` | `~/.agenda-copilot/agenda-sandbox.db` (override : `AGENDA_SANDBOX_DB_PATH`) | Données de démo jetables |

Fonctionnement :

1. `DataSourceConfig` expose **un seul** bean `DataSource` (`@Primary`, `RoutingDataSource`) qui encapsule deux pools Hikari
   (un par fichier). Les pools ne sont pas des beans : le reste de l'application ne voit que le DataSource de routage.
2. `RoutingDataSource.determineCurrentLookupKey()` lit `AppModeHolder.get()` à **chaque obtention de connexion** ;
   un changement de mode s'applique donc à la **transaction suivante**. Tout le code (repositories, services) est inchangé et
   agnostique du mode.
3. Le mode est **en mémoire uniquement** : un redémarrage ramène toujours en `PRODUCTION` (choix de sécurité).
4. Le schéma de la base réelle est géré par Hibernate au démarrage (`ddl-auto: update`). Celui de la sandbox est créé à la
   première bascule par `SettingsService.ensureSandboxSchema()` (`SchemaManager.exportMappedObjects`) si la table `topic_items` est absente.
5. À la première bascule en sandbox (base vide), les données de démo (`DEMO-ALPHA`, `DEMO-BETA`, `DEMO-GAMMA`, `DEMO-DELTA`, `DEMO-EPSILON`) sont insérées automatiquement.

API (`SettingsController`, préfixe `/api/settings`) :

| Méthode | Route | Effet |
|---|---|---|
| GET | `/mode` | `{ "mode": "PRODUCTION" \| "TEST_SANDBOX" }` |
| PUT | `/mode` | Body `{ "mode": ... }` — bascule (crée le schéma/seed sandbox si besoin) |
| POST | `/sandbox/reset` | Vide la sandbox (204). **409 si mode ≠ TEST_SANDBOX** |
| POST | `/sandbox/seed` | Vide puis réinsère les données de démo (204). **409 si mode ≠ TEST_SANDBOX** |

Garde-fou : `resetSandbox()` / `seedDemoData()` appellent `requireSandbox()` ; elles ne peuvent **jamais** supprimer des données réelles.

Frontend (`App.vue`) : « Mode test (démo) » dans le menu ⋯ ; en sandbox, un bandeau « Mode test » avec « Réinitialiser la démo »
(enchaîne `reset` puis `seed`) et « Quitter » s'affiche sous l'en-tête. Au changement de mode, les overlays sont fermés et le dashboard rechargé.
Ne pas utiliser `confirm()`/`alert()` : le `WKWebView` du lanceur n'implémente pas `WKUIDelegate` (`confirm()` retourne toujours `false`).

## 6. Flux de données

```
BrainDumpInput ──POST /api/signals {content}──► AgendaController.postSignal
   └► DecisionEngineService.processSignal  (@Transactional)
        1. persiste SignalLog (texte brut)
        2. charge les sujets non DONE (contexte)
        3. extractProjectBlocks() : regex "PROJET - …" / "PROJET : …" (en-têtes en MAJUSCULES)
        4. buildUserPrompt() (sujets actifs + sujets détectés + message)
        5. OllamaClient.generate(SYSTEM_PROMPT, userPrompt) → JSON → SignalAnalysisResult
           (échec/JSON invalide ⇒ buildFallbackResult, mode déterministe hors-ligne)
        6. normalizeUpdates() : 1 update par sujet, rien hors périmètre, projets manquants complétés de façon déterministe
        7. updateOrCreateTopic() pour chaque sujet (clé : titre, insensible à la casse)
        8. sauvegarde un nouvel AdvisoryState
   ◄── { analysis, dashboard }
App.vue : GET /api/dashboard ─► AgendaDashboardService.getDashboard() ─► AdvisoryHero / ActionableList / WaitingList / Journal
Actions : PATCH /api/topics/{id}/done | /snooze | /{id}, DELETE /api/topics/{id}, GET /api/topics/{id}/signals
```

Le tri du dashboard est fait en mémoire (`QUICK_WIN` d'abord pour les actionnables ; `wakeUpAt` croissant pour les sujets en attente).

## 7. Règles d'isolation et de sécurité du LLM (impératives)

Le `SYSTEM_PROMPT` de `DecisionEngineService` encode des règles qu'il ne faut **jamais** affaiblir :

1. **Isolation des projets** : chaque sujet est traité indépendamment, avec uniquement son propre bloc de texte ; aucune fusion,
   aucune fuite d'information, de date ou de personne d'un sujet vers un autre ; les sujets non mentionnés ne sont pas modifiés ;
   aucun sujet inventé. Les sujets actifs ne sont que du **contexte**.
2. **Anti-hallucination** : seulement les faits fournis ; pas de domaine métier inventé ; `null`/`UNKNOWN` si incertain ;
   ne pas développer les sigles (ABR, KIT, PRP…).
3. **Sortie JSON stricte** selon le schéma `topicUpdates[] + recommendationText + suggestedTopicTitle + reasoning`.
4. `temperature = 0.0`, `format: json`.
5. **Défense en profondeur côté code** (ne pas la supprimer en modifiant le prompt) : `extractProjectBlocks` + `normalizeUpdates`
   écartent toute mise à jour hors périmètre et réinjectent un résultat déterministe si le modèle omet un projet.
6. **Isolation par base** : le prompt n'est construit qu'à partir de la base **active** (via le routage de DataSource).
   Les données sandbox ne sont jamais envoyées avec des données de production, et inversement. Ne jamais lire les deux bases dans une même requête.
7. Les sujets de démo utilisent des noms génériques `DEMO-*` et des résumés neutres pour ne pas polluer/induire le modèle.

Quand on modifie le prompt : mettre à jour `DecisionEngineServiceTest` (le LLM y est toujours mocké) et conserver les règles 1–3 telles quelles.

## 8. Configuration

`backend/src/main/resources/application.yml` :
- `spring.datasource.url` → base de production (`AGENDA_DB_PATH`).
- `agenda.sandbox.url` → base sandbox (`AGENDA_SANDBOX_DB_PATH`).
- Ollama : la classe `OllamaProperties` lit **`agenda.ollama.*`** (`base-url`, `model` = `gpt-oss:latest`, `temperature`, `timeout-seconds`).
  Les clés `spring.ai.ollama.*` du YAML ne sont **pas** utilisées par le code (pas de Spring AI). Si le modèle configuré n'est pas
  installé, `OllamaClient.resolveModel()` choisit le premier modèle installé.
- Port HTTP : 8080. Le répertoire `~/.agenda-copilot/` doit exister (SQLite ne crée pas les dossiers) ; il contient aussi `app.log` pour l'app macOS.

## 9. Build, exécution et tests

Prérequis : Java 21, Maven 3.8+, Node 18+, Ollama (`ollama serve` + un modèle), Xcode CLT (`swift`, `swiftc`, `sips`, `iconutil`, `codesign`).

```bash
./start.sh                         # Dev : API http://localhost:8080 + UI http://localhost:5173 (hot reload)
cd backend && mvn test             # Tous les tests backend (aucun appel Ollama réel)
cd frontend && npm run build       # Build Vite → backend/src/main/resources/static
./build-macos-app.sh               # npm build → mvn clean package -DskipTests → icône → "Agenda Copilot.app" (+ ~/Applications)
```

Règles de test :
- `src/test/resources/application.properties` redirige **les deux** bases vers `target/test-agenda.db` et `target/test-agenda-sandbox.db` :
  un test ne doit jamais toucher `~/.agenda-copilot/`.
- `OllamaClient` est toujours remplacé par `@MockBean`.
- Les bases de test persistent entre exécutions : nettoyer les tables utilisées dans `@BeforeEach` (topics **et** signal logs).
- Les tests qui changent de mode doivent revenir en `PRODUCTION` dans un `@AfterEach` (le contexte Spring est partagé entre classes de test).
  Voir `SettingsControllerTest`.
- Après toute modification du backend ou du frontend, relancer `mvn test` puis `./build-macos-app.sh` pour régénérer l'app.

## 10. Checklist pour un futur agent

1. Lire ce fichier, puis `DecisionEngineService` (cœur métier) et `SettingsService` (modes).
2. Ne jamais écrire dans `~/.agenda-copilot/agenda.db` depuis un test, un seed ou un script.
3. Toute nouvelle opération destructive de masse doit être protégée par `requireSandbox()`.
4. Toute nouvelle entité : l'ajouter au modèle ; Hibernate crée le schéma de production au démarrage et celui de la sandbox à la bascule
   (`exportMappedObjects` ne s'exécute que si `topic_items` n'existe pas : une sandbox déjà créée n'est **pas** migrée — supprimer
   `agenda-sandbox.db` après un changement de schéma).
5. Frontend : pas de `confirm()`/`alert()`, utiliser `triggerNotification`. Les couleurs passent par les jetons Tailwind (`bg-surface`, `text-ink`, `text-muted`, `border-line`, `text-accent`…) définis dans `style.css`
   (deux thèmes : `theme-light` / `theme-dark`). Une seule couleur d'accent, réservée à ce qui demande une action ; pas d'emoji ni de pastilles colorées.
   La suppression se confirme en deux clics dans `ProjectDetailDrawer`.
6. Ne pas éditer `backend/src/main/resources/static/` (généré par Vite).
7. Mettre à jour `README.md` et ce fichier à chaque changement d'architecture.
