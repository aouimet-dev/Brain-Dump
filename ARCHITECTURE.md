# ARCHITECTURE.md — Agenda Copilot

> Référence pour tout agent/développeur qui reprend le projet. Décrit l'état **réel** du code.
> À mettre à jour dans le même commit que tout changement d'architecture.

## 1. Vue d'ensemble

Agent administratif local : l'utilisateur converse en langage naturel ; un LLM local (Ollama) **interprète**,
le code **valide contre la base** de quel projet il s'agit, applique les changements et un moteur déterministe
décide de la prochaine tâche. Livré en application de bureau Windows/macOS via `jpackage`.

## 2. Stack (volontairement minimale)

| Couche | Technologie |
|---|---|
| Backend | Java 25, Spring Boot 4.2 (webmvc, data-jpa, validation). Pas de Lombok |
| Persistance | SQLite (`sqlite-jdbc`) + `hibernate-community-dialects`, `ddl-auto: update` |
| LLM | Ollama `/api/chat` avec sortie JSON **contrainte par schéma** (`format`), via `RestClient` (`OllamaClient`, ~100 lignes) |
| Frontend | Vue 3 (`<script setup>`), Vite 6, Tailwind 3, `lucide-vue-next` |
| Bureau | `jpackage` (runtime embarqué) + `DesktopLauncher` (Windows : fenêtre Edge/Chrome `--app` ; macOS : lanceur Swift natif, fenêtre WebKit) |
| Tests | JUnit 5, AssertJ, Mockito (`@MockitoBean OllamaClient`), MockMvc |

Langue : UI, prompts, messages et logs en **français**. Code idiomatique Java 25 : records, interfaces scellées,
`switch` à motifs (dont `case null`, motifs d'enregistrement), variables anonymes `_`, `List.getFirst/reversed`,
`Stream.mapMulti`, `Math.clamp`.

## 3. Packages (`backend/src/main/java/com/agenda`)

```
AgendaApplication            main : crée ~/.agenda-copilot, instance unique (desktop), démarre Spring
config/      AppMode, AppModeHolder, RoutingDataSource, DataSourceConfig (2 bases), ClockConfig
llm/         OllamaClient (chat + schéma, choix du modèle), OllamaProperties (record), LlmUnavailableException
topic/       Topic (entité, table topic_items), Note (journal, table signal_logs), enums, TopicService (boutons UI)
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

```
POST /api/assistant/messages {content}
 1. tx lecture : projets ouverts + 10 derniers terminés, priorités, historique, question en suspens
 2. Réponse tapée à une question en suspens ? (« big infra », « nouveau ») → tranchée sans LLM
 3. Hors transaction : OllamaClient.chat(PromptBuilder…, Interpretation.SCHEMA)
      prompt = règles + exemple + CONTEXTE (date, calendrier 21 j, PROJETS avec id/alias, projets nommés,
               PROCHAINE TÂCHE, PRIORITÉS, HORAIRE, conversation récente marquée « déjà traitée »)
      échec / Ollama absent → OfflineInterpreter (en-têtes « PROJET - … », noms connus)
 4. tx écriture, pour chaque action : TopicResolver.resolve(mention, topicId proposé, projets)
      Existing  → TopicUpdater.apply + Note ; alias appris si la mention était nouvelle
      Create    → nouveau Topic
      Ambiguous → Clarification (options : candidats + « Nouveau projet ») stockée dans le message
 5. Réponse : texte du LLM (ou question) + changements ; tableau de bord recalculé
POST /api/assistant/messages/{id}/clarify {option} → applique, apprend l'alias, pose la question suivante s'il y en a
```

`TopicResolver` (déterministe ; la base fait foi, le LLM ne fait que proposer) :
1. correspondance lexicale nette (≥ 0,85, sans rival proche ; exact l'emporte) → projet existant ;
2. id proposé par le LLM et mention compatible (≥ 0,6) ou absente → projet existant ;
3. candidats plausibles (ou id du LLM contredit par la mention) → **question** ;
4. aucun nom compris → question parmi les projets récents ;
5. sinon → **création**.
`Names.similarity` : accents/casse/ponctuation ignorés, mots vides retirés (« le projet »), inclusion de mots, Levenshtein.

`TopicUpdater` (pur, testé) : attente sans date → retour dans 3 jours à 9 h ; dates passées ignorées ;
« attend moi » → à faire ; nouvelle info sur un projet terminé → rouvert ; COMPLETE sur un projet déjà terminé ignoré ;
valeurs illisibles du modèle ignorées (`Enums.parse`).

## 6. Règles du LLM (ne pas affaiblir)

1. **Isolation** : une action par projet, uniquement avec son propre extrait ; jamais de fuite d'info/personne/date entre projets ; aucun projet non mentionné modifié.
2. **Anti-hallucination** : seulement les faits fournis ; `null` si incertain ; sigles non développés.
3. COMPLETE = projet entier fini ; une question ne modifie rien ; la prochaine tâche = n° 1 de PRIORITÉS.
4. `temperature 0`, sortie contrainte par `Interpretation.SCHEMA`.
5. **Défense en profondeur côté code** : `TopicResolver`, déduplication par projet, `TopicUpdater` (validation) — ne pas les retirer en modifiant le prompt.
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
(vide = premier installé de `agenda.ollama.preferred` : 14b → 7–8b → 3–4b), `agenda.ollama.timeout` (120 s), `num-ctx` (8192), `keep-alive` (1 h).

## 11. Tests et règles

```bash
cd backend && ./mvnw test
```
- Bases de test : `target/test-agenda*.db` (jamais `~/.agenda-copilot/`). Nettoyer les tables dans `@BeforeEach`.
- `OllamaClient` simulé (`@MockitoBean`), sauf `ApplicationTest` (vrai client vers un port fermé : vérifie le câblage).
- Logique métier en classes pures testées sans Spring : `TopicResolverTest`, `TopicUpdaterTest`, `PriorityEngineTest`,
  `OfflineInterpreterTest`, `OllamaClientTest` ; parcours complet : `AssistantServiceTest`.
- Les tests qui changent de mode reviennent en PRODUCTION dans `@AfterEach`.

## 12. Checklist pour un futur agent

1. Lire ce fichier, puis `AssistantService`, `TopicResolver`, `PromptBuilder`.
2. Ne jamais écrire dans `~/.agenda-copilot/agenda.db` depuis un test ou un script.
3. Frontend : pas de `confirm()/alert()` ; jetons de couleur Tailwind (`bg-surface`, `text-ink`, `text-muted`, `border-line`, `text-accent`…) définis dans `style.css` ; une seule couleur d'accent.
4. `backend/src/main/resources/static/` est généré par Vite (ignoré par git).
5. Mettre à jour README.md et ce fichier à chaque changement d'architecture.
