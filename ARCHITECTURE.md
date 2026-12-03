# ARCHITECTURE.md — Agenda Copilot

> Référence pour tout agent/développeur qui reprend le projet. Décrit l'état **réel** du code.
> À mettre à jour dans le même commit que tout changement d'architecture.

## 1. Vue d'ensemble

Agent administratif local : l'utilisateur converse en langage naturel ; un LLM local (Ollama) **interprète** en
**3 passes** (extraction des projets → une opération par projet → réponse streamée), le code **valide contre la base**
de quel projet il s'agit, applique les changements (jamais de suppression/fusion sans confirmation) et un moteur
déterministe décide de la prochaine tâche. Livré en application de bureau Windows/macOS via `jpackage`.

## 2. Stack (volontairement minimale)

| Couche | Technologie |
|---|---|
| Backend | Java 25, Spring Boot 4.2 (webmvc, data-jpa, validation). Pas de Lombok |
| Persistance | SQLite (`sqlite-jdbc`) + `hibernate-community-dialects`, `ddl-auto: update` |
| LLM | Spring AI 2.1.0 (`spring-ai-ollama`, BOM ; pas le starter : seul `agenda.ollama.*` configure). `LlmGateway` : `chat` = sortie JSON **contrainte par schéma** (`outputSchema`), temperature 0 ; `stream` = `Flux<Chunk(thinking, content)>`, temperature 0.3, `enableThinking()` ; aucune nouvelle tentative (`RetryTemplate` à 0) pour que le repli hors-ligne soit immédiat |
| Frontend | Vue 3 (`<script setup>`), Vite 6, Tailwind 3, `lucide-vue-next` |
| Bureau | `jpackage` (runtime embarqué) + `DesktopLauncher` (Windows : fenêtre Edge/Chrome `--app` ; macOS : lanceur Swift natif, fenêtre WebKit) |
| Tests | JUnit 5, AssertJ, Mockito (`@MockitoBean LlmGateway`), MockMvc ; frontend : `node --test` |

Langue : UI, prompts, messages et logs en **français**. Code idiomatique Java 25 : records, interfaces scellées,
`switch` à motifs (dont `case null`, motifs d'enregistrement), variables anonymes `_`, `List.getFirst/reversed`,
`Stream.mapMulti`, `Math.clamp`.

## 3. Packages (`backend/src/main/java/com/agenda`)

```
AgendaApplication            main : crée ~/.agenda-copilot, instance unique (desktop), démarre Spring
config/      AppMode, AppModeHolder, RoutingDataSource, DataSourceConfig (2 bases), ClockConfig
llm/         LlmGateway (Spring AI : chat + schéma, stream, choix du modèle), OllamaProperties (record), LlmUnavailableException
topic/       Topic (entité, table topic_items), Note (journal, table signal_logs), enums, TopicService (boutons UI, merge)
planning/    PriorityEngine (pur, score + raisons), DashboardService (next/queue/waiting/done/agenda)
assistant/   L'agent — voir §5
settings/    SettingsService/Controller : mode PRODUCTION/TEST_SANDBOX, démo, statut LLM
web/         AgendaController (/api/dashboard, /api/topics/**)
desktop/     DesktopLauncher (profil `desktop` uniquement)
```

## 4. Modèle de données

- `Topic` (`topic_items`) : `title`, `aliases` (TEXT, un par ligne : noms appris), `currentSummary`, `nextStep`
  (**prochaine action concrète**), `state` (`ACTIONABLE | WAITING_ON_OTHER | SNOOZED | DONE`), `waitingOn`, `wakeUpAt`,
  `dueOn`, `priority` (`HIGH | NORMAL | LOW`), `estimatedEffort` (`QUICK_WIN | DEEP_WORK | UNKNOWN`), dates.
  Les noms de colonnes historiques sont conservés (bases existantes migrées par `ddl-auto: update`).
- `Note` (`signal_logs`) : ce que l'utilisateur a dit sur un projet (extrait propre au projet).
- `ChatMessage` (`chat_messages`) : conversation ; `changes` (JSON des `Change`) et `pending` (JSON d'une `Clarification`).

## 5. Pipeline de l'agent (`AssistantService`)

Un message passe par 3 passes ; chacune a son prompt court et dédié, et réutilise le contexte commun de
`PromptBuilder.context` (date, calendrier 21 j, PROJETS avec id/alias, projets nommés, PROCHAINE TÂCHE, PRIORITÉS,
HORAIRE, conversation récente marquée « déjà traitée »). Les appels LLM se font **hors transaction**.

```
Message → [Passe 1 : mentions] → TopicResolver → (ambigu ? question de clarification)
       → [Passe 2 : 1 appel / projet → Operation] → (DELETE / MERGE_INTO ? confirmation)
       → application en transaction → [Passe 3 : réponse streamée] → UI
```

1. **Lecture** (tx) : projets ouverts + 10 derniers terminés, priorités, historique, question en suspens.
   Une réponse tapée à une question en suspens (« big infra », « nouveau », « oui », « annule ») est tranchée **sans LLM**.
2. **Passe 1 — extraction** (`Pass1PromptBuilder`, schéma `Extraction`) : `{question, mentions:[{mention, excerpt, suggestedTopicId, relation?}]}`.
   Rôle unique : identifier **tous** les projets cités (y compris nouveaux) avec leur extrait propre. `relation`
   (`MERGE_INTO:<nom>`) sert aux fusions. Les mentions du même projet sont fusionnées (extraits joints par « ; »).
   `question=true` ou aucune mention → **repli** sur le prompt principal (`PromptBuilder.SYSTEM`, schéma `Interpretation`) ;
   sa réponse libre tient lieu de texte pour une question pure (aucune modification).
3. **Résolution** (`TopicResolver`, déterministe, voir plus bas) : projet existant / création / ambigu.
4. **Passe 2 — opération par projet** (`Pass2PromptBuilder`, schéma `Operation`) : un appel LLM par projet **certain**
   (existant ou nouveau) qui ne voit que sa fiche et son extrait (aucune contamination entre projets). Les mentions
   douteuses n'ont pas d'opération : elles sont analysées après la réponse de l'utilisateur. Échec LLM → simple note.
5. **Application** (tx, `execute` → `TopicUpdater.apply` + `Note`) ; alias appris si la mention était un nouveau nom.
   Ambigu → `Clarification` (options : candidats + « Nouveau projet »), stockée dans le message (`pending`).
   Plusieurs questions → une à la fois, les projets douteux d'abord, puis les confirmations.
6. **Passe 3 — réponse** (`Pass3PromptBuilder`) : rédigée **après** application à partir des `Change` réellement
   appliqués (« CHANGEMENTS APPLIQUÉS »), pas de ce que le modèle « croyait » faire. Seulement en mode streamé, et
   seulement si le texte n'est pas une question/confirmation du code. Le message assistant n'est persisté qu'une fois complet.
   **Hors-ligne** (passe 1 → `LlmUnavailableException`) : `OfflineInterpreter` (en-têtes « PROJET - … », noms de projets connus,
   `Interpretation` converti en `Operation`) + texte fixe ; la passe 3 n'est pas tentée.

### Opérations disponibles (`Operation`, passe 2)

`kind` : `UPDATE`, `COMPLETE`, `POSTPONE`, `REOPEN`, `RENAME`, `DELETE`, `MERGE_INTO` (+ `mergeTarget`).
Chaque champ modifiable (`title`, `summary`, `nextStep`, `state`, `waitingOn`, `wakeUpDate`, `dueDate`, `priority`,
`effort`) est **tri-état** `{mode: UNCHANGED | SET | CLEAR, value}` : un `null` n'est jamais ambigu (absent/illisible =
`UNCHANGED`). Les alias s'ajoutent / se retirent par `addAliases` / `removeAliases`. Aucun champ n'a été ajouté à `Topic`.
`RENAME` pose le nouveau titre et garde l'ancien comme alias. `Change.Kind` : `CREATED, UPDATED, WAITING, POSTPONED,
COMPLETED, REOPENED, RENAMED, CLEARED, ALIASED, MERGED, DELETED`.

### Confirmation (supprimer / fusionner)

`DELETE` et `MERGE_INTO` ne sont **jamais** appliqués par `TopicUpdater` (il lève `IllegalArgumentException`) : ils
deviennent une `DestructiveRequest` portée par `Clarification.requests`, avec options **Confirmer (0) / Annuler (1)**
dans un message assistant (même mécanisme `pending` que la clarification). Confirmer exécute en transaction (l'existence
de la source et de la cible est revérifiée) ; Annuler efface l'attente. Plusieurs demandes sont confirmées une à la fois.
Fusion (`TopicService.merge`, `@Transactional`) : notes déplacées vers la cible, titre + alias de la source ajoutés comme alias
(sans doublon de casse), source supprimée ; source = cible refusé (400) ; **fusion sans cible reconnue = non confirmable**
(« dis-moi son nom », rien de modifié). Réponses tapées : `oui / confirme / ok / vas-y…` → Confirmer ; `non / annule /
laisse tomber…` → Annuler (le « non » l'emporte) ; toute autre phrase = nouveau message (demande abandonnée).

### Endpoints

| Endpoint | Rôle |
|---|---|
| `GET /api/assistant/messages` | historique |
| `POST /api/assistant/messages {content}` | non streamé : passes 1-2 + application, texte du code (jamais de passe 3) |
| `POST /api/assistant/messages/stream {content}` | **SSE** (voir ci-dessous) |
| `POST /api/assistant/messages/{id}/clarify {option}` | bouton : projet choisi, ou Confirmer / Annuler ; option invalide → 400, plus d'attente → 409 |

### Streaming SSE (`AssistantController` → `AssistantStreamer`)

`text/event-stream;charset=UTF-8`, `fetch` + `ReadableStream` côté front (un `EventSource` ne fait pas de POST). Chaque
événement : `event: <nom>\ndata: <JSON sur une ligne>\n\n`. Ordre garanti : `step`* → (`thinking`* → `token`*) → `done` | `error`.

| Événement | `data` | Sens |
|---|---|---|
| `step` | `{"text"}` | progression lisible (« Je cherche les projets… », « Analyse de « X »… », « J'applique les changements… », « Je rédige la réponse… ») |
| `thinking` | `{"text"}` | fragment de réflexion à concaténer ; facultatif (modèle sans thinking) ; **jamais persisté** |
| `token` | `{"text"}` | fragment de réponse à concaténer. Question du code, réponse tapée, hors-ligne ou échec de la passe 3 : texte du code en **un seul** `token` |
| `done` | `{messages, dashboard}` | `AssistantTurn` final avec les messages **persistés** (`changes`, `options`) : **fait foi**, remplace le texte accumulé |
| `error` | `{"message"}` | échec inattendu (base, bug) ; un LLM indisponible n'en est pas un (repli → `done`) |

Implémentation : `AssistantService.stream(content, Consumer<AssistantEvent>)` et `send` partagent `converse(...)` (consommateur nul
pour `send`). Traitement sur un **thread virtuel** ; `SseEmitter` (délai global 10 min) ; `LlmGateway.stream` consomme le `Flux` par
`blockLast()`. Le thinking est demandé (`enableThinking`) ; si Ollama refuse (400 « … does not support thinking »), la requête est relancée
sans thinking et le modèle est mémorisé jusqu'au redémarrage. Déconnexion : détectée à la prochaine écriture
(`StreamAbortedException`, annule la génération) ; avant l'application rien n'est modifié, après elle le message assistant est enregistré
avec le texte du code. Échec/silence du modèle pendant la passe 3 → texte du code (les changements restent appliqués).

Frontend : `api.js` (`streamPost` + `createSseParser`, testé par `frontend/test/sse.test.mjs`) ; `App.vue` garde un message assistant « en cours »
(`live` : étapes, réflexion, texte) ; `AssistantPanel.vue` affiche les étapes, un bloc « Réflexion » repliable (replié par défaut, absent sans thinking)
et le texte incrémental ; au `done`, les messages persistés remplacent le message en cours. Les boutons (projet, Confirmer / Annuler) passent par
`/clarify`. Le proxy de dev Vite (`vite.config.js`) pose `no-cache` / `X-Accel-Buffering: no` sur les flux SSE.

`TopicResolver` (déterministe ; la base fait foi, le LLM ne fait que proposer) :
1. correspondance lexicale nette (≥ 0,85, sans rival proche ; exact l'emporte) → projet existant ;
2. id proposé par le LLM et mention compatible (≥ 0,6) ou absente → projet existant ;
3. candidats plausibles (ou id du LLM contredit par la mention) → **question** ;
4. aucun nom compris → question parmi les projets récents ;
5. sinon → **création**.
`Names.similarity` : accents/casse/ponctuation ignorés, mots vides retirés (« le projet »), inclusion de mots, Levenshtein.

`TopicUpdater` (pur, testé) : applique `SET` / `CLEAR` par champ avec validation et cohérence état ↔ attente ↔ réveil ;
attente sans date → retour dans 3 jours à 9 h ; dates passées ignorées ; « attend moi » → à faire ; « plus d'attente » d'un
projet en attente → à faire ; nouvelle info (pas de simples métadonnées) sur un projet terminé → rouvert ; COMPLETE sur un projet
déjà terminé ignoré ; valeurs illisibles du modèle ignorées (`Enums.parse`). Le détail lisible va dans `Change.detail`.

## 6. Règles du LLM (ne pas affaiblir)

1. **Isolation** : une opération par projet (passe 2 : un appel par projet, avec seulement sa fiche et son extrait) ; jamais de fuite d'info/personne/date entre projets ; aucun projet non mentionné modifié.
2. **Anti-hallucination** : seulement les faits fournis ; `UNCHANGED` / `null` si incertain ; sigles non développés.
3. COMPLETE = projet entier fini ; une question ne modifie rien ; la prochaine tâche = n° 1 de PRIORITÉS.
4. Passes 1-2 : `temperature 0`, sortie contrainte par `Extraction.SCHEMA` / `Operation.SCHEMA` ; passe 3 : texte libre (0.3), basée uniquement sur les changements appliqués.
5. **Défense en profondeur côté code** : `TopicResolver`, déduplication par projet, `TopicUpdater` (validation), **confirmation obligatoire** de DELETE/MERGE_INTO — ne pas les retirer en modifiant le prompt.
6. **Isolation par base** : le prompt n'est construit qu'à partir de la base active.

Petits modèles (7B) : les exemples du prompt et la conversation marquée « déjà traitée » sont essentiels
(sans eux le modèle rejoue l'historique). Tester toute modification du prompt contre un vrai modèle.

## 7. Priorités (`PriorityEngine`, pur)

Score des projets `ACTIONABLE` : priorité (HIGH 30 / NORMAL 15), échéance (retard 50, aujourd'hui 40, demain 30, ≤3 j 20, ≤7 j 10),
retour d'attente < 48 h (10), QUICK_WIN (8), DEEP_WORK le matin (6), jours sans mise à jour (2/j, max 14).
Chaque point a sa raison (affichée par « Pourquoi ? »). `DashboardService` réveille les projets dont `wakeUpAt` est passé.

## 8. Modes PRODUCTION / TEST_SANDBOX

`RoutingDataSource` aiguille chaque connexion selon `AppModeHolder` (en mémoire, PRODUCTION au démarrage).
Sandbox : `~/.agenda-copilot/agenda-sandbox.db`, schéma (re)créé à la bascule si `chat_messages` manque, données `DEMO-*`.
Reset/seed : **409 hors sandbox** (`requireSandbox()`).

## 9. Bureau et packaging

- `package.ps1` (Windows) / `package.sh` (macOS) : build Vite → `mvnw package` (tests) → `jpackage --type app-image`
  (+ zip ; `.dmg` sur macOS ; installateur `.exe` avec `-Installer` si WiX). jpackage ne compile pas en croisé :
  `.github/workflows/package.yml` construit les deux plateformes.
- Le lanceur passe `-Dspring.profiles.active=desktop` → `application-desktop.yml` (`agenda.desktop=true`, log dans `~/.agenda-copilot/app.log`).
- `DesktopLauncher` : démarre `ollama serve` s'il ne répond pas ; ouvre Edge/Chrome `--app` avec un profil dédié
  (`~/.agenda-copilot/window`) ; **fermer la fenêtre arrête l'application** ; instance unique (2ᵉ lancement = rouvre la fenêtre).
- **macOS** : `package.sh` remplace l'exécutable généré par jpackage par `packaging/macos/AgendaLauncher.swift`
  (`swiftc`, signature ad hoc, `--jlink-options` sans `--strip-native-commands` pour garder `bin/java`). Ce processus Cocoa
  porte l'identité `com.agenda.copilot` (Dock, Cmd+Tab), affiche `http://localhost:8080` dans une `NSWindow` + `WKWebView` et lance
  le JVM embarqué avec les options du `.cfg` + `-Dagenda.window=native`. Dans ce mode `DesktopLauncher` ne démarre que
  Ollama (pas de Chrome, pas d'arrêt sur fermeture de fenêtre) ; clic Dock / Cmd+Tab / relance = comportement AppKit
  (la fenêtre existante revient au premier plan, pas de 2ᵉ instance). Fermer la fenêtre ou quitter envoie SIGTERM au JVM (arrêt gracieux).
- Icônes : `packaging/icons/` (`.ico`, `.icns`, `.png`).

## 10. Configuration (`application.yml`)

`AGENDA_PORT` (8080), `AGENDA_DB_PATH`, `AGENDA_SANDBOX_DB_PATH`, `OLLAMA_HOST`, `AGENDA_OLLAMA_MODEL`
(vide = premier installé de `agenda.ollama.preferred` : 14b → 7–8b → 3–4b). Propriétés `agenda.ollama.*` (`OllamaProperties`) :
`base-url`, `model`, `preferred`, `timeout` (120 s : lecture HTTP, et silence maximal pendant le streaming), `num-ctx` (8192), `keep-alive` (1 h).
Pas d'autoconfiguration Spring AI (`spring.ai.ollama.*` est sans effet).

## 11. Tests et règles

```bash
cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home mvn test   # ou ./mvnw test
cd frontend && npm test            # analyseur SSE (node --test)
```
- **JDK 25 obligatoire** pour `mvn test` (sur macOS le `java` par défaut peut être plus ancien : fixer `JAVA_HOME` comme ci-dessus).
- Bases de test : `target/test-agenda*.db` (jamais `~/.agenda-copilot/`). Nettoyer les tables dans `@BeforeEach`.
- `LlmGateway` simulé (`@MockitoBean`), sauf `ApplicationTest` (vrai client vers un port fermé : vérifie le câblage).
- Logique métier en classes pures testées sans Spring : `NamesTest`, `TopicResolverTest`, `TopicUpdaterTest`, `PriorityEngineTest`,
  `OfflineInterpreterTest`, `LlmGatewayTest` (faux serveur Ollama NDJSON : options, thinking, repli sans thinking) ;
  parcours complet : `AssistantServiceTest` (passes 1-2, confirmations) ; streaming : `AssistantStreamingTest` (ordre des événements),
  `AssistantStreamControllerTest` (format SSE réel, MockMvc asynchrone).
- Le thinking réel et la qualité des prompts ne sont **pas** couverts par les tests : à vérifier à la main contre un vrai Ollama.
- Les tests qui changent de mode reviennent en PRODUCTION dans `@AfterEach`.

## 12. Checklist pour un futur agent

1. Lire ce fichier, puis `AssistantService`, `TopicResolver`, `Pass1/2/3PromptBuilder`, `Operation`, `TopicUpdater`.
2. Ne jamais écrire dans `~/.agenda-copilot/agenda.db` depuis un test ou un script.
3. Frontend : pas de `confirm()/alert()` ; jetons de couleur Tailwind (`bg-surface`, `text-ink`, `text-muted`, `border-line`, `text-accent`…) définis dans `style.css` ; une seule couleur d'accent.
4. `backend/src/main/resources/static/` est généré par Vite (ignoré par git).
5. Mettre à jour README.md et ce fichier à chaque changement d'architecture.
