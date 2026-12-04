# ARCHITECTURE.md — Brain Dump

> Référence pour tout agent ou développeur qui reprend le projet. Décrit l'état **réel** du code.
> À mettre à jour dans le même commit que tout changement d'architecture.

## 1. Le besoin

Je gère beaucoup de choses en parallèle. Je vide ma tête en langage naturel, **en lot**, sans attendre ; l'app trie en
tâches classées par **catégorie libre** et me propose **ma prochaine tâche** sans que j'aie à y réfléchir.

Principe : **la BD se souvient, le modèle réfléchit, le code garde-fou.**

## 2. Deux vitesses

| | **Triage** (rapide) | **Réflexion** (profonde, en arrière-plan) |
|---|---|---|
| Quand | dès qu'un dump arrive ; tous les dumps en attente = 1 appel | file vide + `braindump.reflection-delay` (20 s) sans nouveau dump, `/next`, ou 3 s après Terminer / Reporter / Reprendre / Supprimer |
| Modèle | rapide, temp 0, thinking coupé | modèle de réflexion, temp 0.2, thinking demandé |
| Fait | crée / met à jour / termine des tâches, catégorise, marque les quick wins | condense les notes en résumés, choisit la prochaine tâche + pourquoi, 0 à 3 observations |
| Prompt | `resources/prompts/triage.st` | `resources/prompts/reflection.st` |
| Sortie | `dto/Triage` (schéma JSON écrit à la main) | `dto/Reflection` (idem) |

**Le chat n'entre jamais dans le contexte.** Les dumps servent à l'affichage ; le modèle ne voit que les tâches ouvertes
(60 au plus, les plus pertinentes : échéance la plus proche puis les plus récentes). Le triage ajoute le brut dans
`Task.notes` ; la réflexion le condense dans `Task.summary` et vide `notes` : la taille du prompt dépend du nombre de
tâches, pas du temps d'utilisation.

## 3. Packages (`backend/src/main/java/com/braindump`) — couches Spring classiques

```
BraindumpApplication     main : AppPaths.init (dossier de données), instance unique (desktop), démarre Spring
config/      AppPaths (dossier standard de l'OS), DataSourceConfig (vraie base / base de test, Routing + Mode),
             AppConfig (Clock, worker = ScheduledExecutorService à 1 thread)
desktop/     DesktopLauncher (profil desktop : démarre Ollama, fenêtre Edge/Chrome --app sous Windows)
controller/  DumpController (/api/dumps, /api/reflect), TaskController (/api/dashboard, /api/tasks/**),
             SettingsController (/api/settings/**)
service/     DumpService (file + ordonnancement), TriageService, ReflectionService, TaskService (boutons, tableau de bord,
             import de l'ancienne app), SettingsService (mode test), LlmService (modèles par rôle, appel à schéma, prompts)
repository/  TaskRepository, DumpRepository, RecommendationRepository
model/       Task, Dump, Recommendation (entités JPA)
dto/         Triage, Reflection (sorties des modèles), Dashboard
```

Stack : Java 25, Spring Boot 4.2 (webmvc, data-jpa, validation), Spring AI 2.1 (`spring-ai-starter-model-ollama`,
`ChatClient`), SQLite (`sqlite-jdbc`, sans pool, WAL), Vue 3 + Vite + Tailwind.

## 4. Modèle de données

- `Task` (`tasks`) : `title`, `category`, `status` (`TODO | WAITING | DONE`), `quick`, `summary` (condensé), `notes`
  (brut, `[AAAA-MM-JJ] …` par ligne), `dueOn`, `waitingOn`, `wakeUpAt`, `createdAt`, `updatedAt`, `completedAt`.
  `WAITING` sans `waitingOn` = reportée. Les attentes échues redeviennent `TODO` (`TaskRepository.wakeDue`) en gardant
  `waitingOn` (« de retour d'attente de Paul »).
- `Dump` (`dumps`) : `content`, `status` (`PENDING → PROCESSING → DONE | FAILED`), `changes` (lisibles, un par ligne),
  `attempts`, `error`.
- `Recommendation` (`recommendations`) : `taskId`, `why`, `analysis`, `insights` (un par ligne), `model`. Le tableau de
  bord affiche la dernière, si sa tâche est encore à faire.

## 5. Ordonnancement (`DumpService`, worker unique)

```
POST /api/dumps → Dump PENDING (202) → worker.drain()
drain : tant qu'il y a des PENDING → lot (ids figés) → TriageService.triage(ids)
        file vide → réflexion planifiée à +20 s (annulée et re-planifiée si un dump arrive)
Ollama indisponible → le lot repasse PENDING, nouvel essai après braindump.retry-delay (60 s)
Sortie illisible / inapplicable → tentative comptée ; 2ᵉ échec = FAILED (bouton « Réessayer »)
Démarrage → PROCESSING interrompus remis PENDING, puis drain
```

Un dump arrivé pendant un triage passe au lot suivant, qui voit l'état déjà mis à jour. Un dump arrivé pendant une
réflexion ne l'interrompt pas ; la réflexion n'écrase le résumé d'une tâche que si son `updatedAt` n'a pas changé
depuis la lecture. Tout s'exécute sur un seul thread : jamais deux écritures en même temps.
`DumpService.exclusive(action)` exécute une action pipeline à l'arrêt (changement de base) ; 409 si un triage ou une
réflexion est en cours.

## 6. Garde-fous du code (ne pas retirer en modifiant un prompt)

| Risque | Garde-fou (`TriageService` / `ReflectionService`) |
|---|---|
| UPDATE vers une tâche inconnue | devient CREATE (si titre) ; COMPLETE inconnu ignoré |
| UPDATE rattaché à la mauvaise tâche (fréquent avec un 7B) | `related()` : la note doit partager un mot significatif avec la tâche (titre, résumé, notes, attente) ; sinon CREATE si le titre diffère, sinon « À revoir (non classé) » dans le fil du dump |
| Date passée | ignorée |
| Attente sans date de retour | demain 9 h |
| Date de retour sans attente ni report explicite | ignorée (la tâche n'est pas immobilisée) |
| Catégorie quasi identique (« admin. ») | forme existante reprise (sans accents ni casse) |
| Résumé inventé | seules les tâches qui avaient des notes reçoivent un résumé |
| `nextTaskId` invalide ou en attente | repli : échéance la plus proche, sinon la plus ancienne |

## 7. Modèles (`LlmService`)

Un modèle par rôle : le premier installé de `braindump.models.triage` / `braindump.models.reflection`, ou celui imposé
dans l'interface (mémorisé dans `settings.properties`). Réflexion sans modèle dédié → modèle de triage. `missing` liste
les modèles conseillés absents (affichés avec la commande `ollama pull`). Statut d'Ollama mis en cache 10 s.
Appel : `ChatClient` + `OllamaChatOptions.outputSchema` (JSON contraint), messages déjà rendus (pas de moteur de
gabarit : le texte de l'utilisateur peut contenir des accolades). Un modèle qui refuse l'option thinking est rappelé
sans, et mémorisé. Aucune nouvelle tentative HTTP (`spring.ai.retry.max-attempts: 1`) : `DumpService` gère les reprises.

Leçons des essais réels avec `qwen2.5:7b` : les petits modèles **recopient les exemples** du prompt (ids, phrases) :
exemples fictifs, sans id, placés avant les vraies données ; et ils rattachent volontiers une info à la mauvaise tâche
(d'où `related()`). Toute modification de prompt se vérifie contre un vrai modèle (`docs/banc-essai.md`).

## 8. Mode test et dossier de données

- Dossier (`AppPaths`) : macOS `~/Library/Application Support/Brain Dump/`, Windows `%LOCALAPPDATA%\Brain Dump\`,
  Linux `~/.local/share/brain-dump/` ; `BRAINDUMP_HOME` le remplace. Contient `braindump.db`, `braindump-test.db`,
  `logs/`, `settings.properties`, `window/`.
- Mode test : `VACUUM INTO` copie la vraie base dans la base de test, puis le `Routing` y aiguille toutes les connexions.
  Rien n'est écrit dans la vraie base tant qu'on y est. « Refaire la copie » recopie ; « Quitter » revient à la vraie base.
  Toujours REAL au démarrage.
- Premier démarrage (la base réelle n'existait pas) : les projets ouverts de `~/.agenda-copilot/agenda.db` (ancienne
  app) sont importés en tâches, base d'origine ouverte en lecture seule (`ATTACH … ?mode=ro`).

## 9. API

| Endpoint | Rôle |
|---|---|
| `POST /api/dumps {content}` | 202, mis en file |
| `GET /api/dumps?limit=50` | fil des dumps |
| `POST /api/dumps/{id}/retry` | remet un dump FAILED en file |
| `POST /api/reflect` | réflexion immédiate |
| `GET /api/dashboard` | `{next:{task,why,analysis,model,at}, insights, quickWins, todo, waiting, done, agenda, categories, status}` |
| `PATCH /api/tasks/{id}/done · /snooze {days} · /reopen`, `PATCH /api/tasks/{id} {title,category,dueOn,quick}`, `DELETE` | actions manuelles |
| `GET/PUT /api/settings/mode {mode: REAL\|TEST}`, `POST /api/settings/test/reset` | mode test |
| `GET /api/settings/llm`, `PUT /api/settings/llm/{triage\|reflection} {model}` | modèles |

`status` = `{ollama, triageModel, reflectionModel, missing, installed, pending, processing, reflecting, reflectionAt,
nextRetryAt, lastError, mode, testCopiedAt}` : c'est la barre d'état de l'interface.

## 10. Frontend (`frontend/src`)

`App.vue` (barre d'état, rafraîchissement toutes les 2 s quand le pipeline travaille, 30 s sinon ; commandes),
`DumpPanel` (zone toujours active, autocomplétion des commandes `/next /test /reset /aide`, fil des dumps),
`AdvisoryHero` (prochaine tâche, pourquoi, réflexion repliable, observations), `TaskList` (Quick wins, Ensuite),
`AgendaList`, `WaitingList`, `TaskDirectory` (par catégorie), `TaskDrawer`. Pas de `confirm()/alert()` (WKWebView).

## 11. Bureau et packaging

`package.sh` (macOS) / `package.ps1` (Windows) : Vite → `mvnw package` (tests) → `jpackage`. Sur macOS,
`packaging/macos/BrainDumpLauncher.swift` remplace l'exécutable jpackage (identité Dock `com.braindump.app`, fenêtre
WKWebView, lance le JVM avec `-Dbraindump.window=native`, journal dans `…/Brain Dump/logs/app.log`).
`.github/workflows/package.yml` construit les deux sur un tag `v*` (jpackage ne compile pas en croisé).

## 12. Tests

```bash
cd backend && ./mvnw test     # JDK 25 obligatoire
cd frontend && npm test       # commandes et état du pipeline
```
- Bases de test dans `target/`, ancienne base pointée vers un fichier absent (`src/test/resources/application.properties`).
- `PipelineTest` (`@MockitoSpyBean LlmService`) : lots, réflexion unique après un lot, garde-fous, Ollama indisponible,
  sortie illisible → FAILED → Réessayer. `ApiTest` : contrats HTTP, mode test par copie. `TaskServiceTest` : import de
  l'ancienne app, `related()`, catégories. `ApplicationTest` : vrai client vers un port fermé (échec rapide).
- `Await.exclusive` remet le pipeline au repos entre les tests (le worker est partagé par le contexte Spring).
- La qualité du jugement des modèles n'est pas testée automatiquement : voir `docs/banc-essai.md`.
