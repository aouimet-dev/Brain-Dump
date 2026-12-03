# Plan — Agent en 3 passes, Spring AI, streaming et modification complète des projets

## Vue d'ensemble

**Objectif** : trois nouveautés demandées pour l'assistant conversationnel.

1. **Spring AI + streaming** : remplacer le client REST maison ([`OllamaClient.java`](backend/src/main/java/com/agenda/llm/OllamaClient.java)) par Spring AI et streamer vers le chat la réflexion du modèle (thinking, ex. qwen3), des étapes de progression et la réponse finale token par token.
2. **Meilleure compréhension** : un seul message qui parle de plusieurs projets (ex. « ABR » et « ats-client ») doit être compris. Approche choisie : **deux passes d'analyse** (extraction des mentions, puis un appel ciblé par projet) suivies d'une **réponse finale streamée**.
3. **Modifier l'état d'un projet par la conversation** : corriger/remplacer/effacer n'importe quel champ existant, renommer, gérer les alias, supprimer ou fusionner des projets. **Aucun nouveau champ** (pas de « scope »).

**Décisions confirmées avec l'utilisateur**
- Pipeline : Passe 1 (extraction) → `TopicResolver` déterministe → Passe 2 (un appel par projet, opérations explicites SET / CLEAR / inchangé) → application en transaction → Passe 3 (réponse streamée).
- Supprimer / fusionner : **confirmation obligatoire** (boutons Confirmer / Annuler, même mécanisme que la clarification actuelle). Les autres changements s'appliquent directement.
- Streaming : thinking dans un bloc repliable + étapes de progression + réponse finale token par token. La réflexion **n'est pas persistée** en base.
- Les endpoints non streamés actuels restent pour clarification/confirmation. [`OfflineInterpreter`](backend/src/main/java/com/agenda/assistant/OfflineInterpreter.java) reste le repli quand le LLM est indisponible.
- Le code déterministe ([`TopicResolver`](backend/src/main/java/com/agenda/assistant/TopicResolver.java), [`TopicUpdater`](backend/src/main/java/com/agenda/assistant/TopicUpdater.java)) reste l'arbitre : le LLM propose, le code valide et applique.

**État actuel (vérifié dans le code)**
- Stack : Spring Boot 4.2.0, Java 25, `spring-boot-starter-webmvc` ([`pom.xml`](backend/pom.xml)). Aucune dépendance Spring AI.
- Un seul appel LLM par message : `ollama.chat(prompt, schema, Interpretation.class)` avec `"stream": false` et `format` = JSON schema ([`OllamaClient.chat`](backend/src/main/java/com/agenda/llm/OllamaClient.java:73), [`AssistantService.send`](backend/src/main/java/com/agenda/assistant/AssistantService.java:78)).
- Le LLM ne peut produire que `NOTE`, `COMPLETE`, `POSTPONE` ([`Interpretation.java`](backend/src/main/java/com/agenda/assistant/Interpretation.java:13)). `TopicUpdater.note` ne peut pas effacer une valeur (les chaînes vides/null sont ignorées), ni renommer, supprimer ou fusionner. Le titre et la suppression n'existent que via REST (`PATCH/DELETE /api/topics/{id}`, [`TopicService`](backend/src/main/java/com/agenda/topic/TopicService.java)).
- Un seul prompt système géant décrit tout le travail ([`PromptBuilder.SYSTEM`](backend/src/main/java/com/agenda/assistant/PromptBuilder.java:18)).
- Frontend : Vue 3, `fetch` JSON non streamé ([`api.js`](frontend/src/api.js), [`App.vue`](frontend/src/App.vue:86), [`AssistantPanel.vue`](frontend/src/components/AssistantPanel.vue)) ; seul indicateur actuel = points « thinking » (booléen).
- Documentation Spring AI 2.0 (vérifiée via Context7) : `OllamaChatOptions.outputSchema(...)`, `enableThinking()`, thinking exposé dans `getMetadata().get("thinking")`, `chatModel.stream(...)` retourne un `Flux<ChatResponse>`.

## Flux cible

```
Message → [Passe 1 : mentions] → TopicResolver → (ambigu ? question de clarification)
       → [Passe 2 : 1 appel / projet → opérations] → (DELETE/MERGE ? confirmation)
       → application en transaction → [Passe 3 : réponse streamée] → UI
Événements SSE : step, thinking, token, done (AssistantTurn), error
```

## Hypothèses / points à valider pendant l'implémentation
- La version de Spring AI compatible avec Spring Boot 4.2.0 doit être vérifiée (BOM Spring AI 2.x) avant d'ajouter la dépendance ; si incompatible, arrêter et revenir vers l'utilisateur.
- Les modèles préférés (qwen2.5, qwen3, llama3.1, mistral, gemma3…) ne supportent pas tous le thinking : le streaming doit fonctionner sans thinking.
- La cause exacte de l'échec « ABR + ats-client » n'est pas connue : elle est d'abord reproduite par un test (sous-tâche 2) avant de conclure sur un correctif.

---

## Sous-tâches

Chaque sous-tâche est indépendante, relue et validée par l'utilisateur avant la suivante.

### 1. Migration vers Spring AI (sans changement de comportement)

**Intent** : introduire Spring AI comme couche d'accès au LLM, en conservant le pipeline actuel à un seul appel, pour isoler le risque de migration.

**Expected Outcomes**
- Dépendance Spring AI Ollama ajoutée, compatible Spring Boot 4.2.0, build vert.
- Un composant (ex. `LlmGateway`) remplace `OllamaClient` : appel structuré avec `outputSchema`, sélection de modèle (`selectModel`, `selectedModel`), statut (`status`), `LlmUnavailableException` conservée.
- Les propriétés `agenda.ollama.*` (base-url, model, timeout, keep-alive, num-ctx, preferred) restent honorées ; temperature 0.
- Comportement de `AssistantService.send` inchangé ; tests existants verts.

**Todo List**
1. Vérifier la version de Spring AI compatible Spring Boot 4.2.0 (BOM) et ajouter la dépendance dans [`pom.xml`](backend/pom.xml).
2. Concevoir le composant d'accès LLM : construction d'un `OllamaChatModel`/`ChatClient` avec les options (modèle choisi dynamiquement via `/api/tags` ou l'API Spring AI, `numCtx`, `keepAlive`, temperature 0, `outputSchema`).
3. Porter `status()`, `selectModel()`, `pickModel()` (logique de modèle préféré) et la conversion des erreurs vers `LlmUnavailableException`.
4. Brancher [`AssistantService`](backend/src/main/java/com/agenda/assistant/AssistantService.java) et [`SettingsController`](backend/src/main/java/com/agenda/settings/SettingsController.java) sur le nouveau composant ; adapter `PromptBuilder.Message` si nécessaire.
5. Supprimer `OllamaClient` et ses tests devenus caducs ; porter les tests utiles ([`OllamaClientTest`](backend/src/test/java/com/agenda/llm/OllamaClientTest.java) pour `pickModel`).
6. Adapter les `@MockitoBean OllamaClient` des tests ([`AssistantServiceTest`](backend/src/test/java/com/agenda/assistant/AssistantServiceTest.java), [`AgendaControllerTest`](backend/src/test/java/com/agenda/web/AgendaControllerTest.java), [`SettingsControllerTest`](backend/src/test/java/com/agenda/settings/SettingsControllerTest.java), [`ApplicationTest`](backend/src/test/java/com/agenda/ApplicationTest.java)).
7. Mettre à jour [`ARCHITECTURE.md`](ARCHITECTURE.md) (section LLM) et [`README.md`](README.md) si nécessaire ; vérifier que le packaging `jpackage` ([`package.sh`](package.sh), [`package.ps1`](package.ps1)) n'est pas affecté.

**Relevant Context**
- [`OllamaClient.java`](backend/src/main/java/com/agenda/llm/OllamaClient.java), [`OllamaProperties.java`](backend/src/main/java/com/agenda/llm/OllamaProperties.java), [`application.yml`](backend/src/main/resources/application.yml).
- Fichiers qui référencent `OllamaClient` : `AssistantService`, `PromptBuilder`, `SettingsController` et 5 tests.

**Status** — `[x] done`

---

### 2. Reproduire et corriger la compréhension multi-projets (ABR + ats-client)

**Intent** : comprendre pourquoi un message citant deux projets n'est pas compris, et le verrouiller par des tests de non-régression, avant de restructurer le pipeline.

**Expected Outcomes**
- Un test reproduit le scénario « message avec ABR et ats-client » (mocks LLM + résolution) et identifie la cause : prompt, `Names.similarity` avec le trait d'union, `TopicResolver` (ambiguïté), déduplication `touched`, ou comportement du modèle.
- Cause documentée dans ce plan (section « Notes pour les sous-tâches suivantes »).
- Cas de test réutilisables pour les sous-tâches 3 et 4 (phrases à plusieurs projets, surnoms, tirets, sigles, projets nouveaux + existants).

**Todo List**
1. Lire [`Names.java`](backend/src/main/java/com/agenda/assistant/Names.java) (`key`, `similarity`, `appearsIn`, `wordCount`) et les tests existants ([`TopicResolverTest`](backend/src/test/java/com/agenda/assistant/TopicResolverTest.java), `AssistantServiceTest.severalProjectsInOneMessageStayIsolated`).
2. Écrire des tests de résolution avec noms de style « ABR » / « ats-client » (alias, casse, trait d'union, mention partielle) pour détecter une ambiguïté ou une mauvaise normalisation.
3. Corriger la cause déterministe si elle est trouvée (normalisation/similarité/résolution), sans changer les seuils `SURE`/`MAYBE` sans justification.
4. Demander à l'utilisateur le message exact et le comportement observé si la cause n'est pas reproductible hors LLM ; noter la conclusion.

**Relevant Context**
- [`TopicResolver.java`](backend/src/main/java/com/agenda/assistant/TopicResolver.java:32), [`AssistantService.execute`](backend/src/main/java/com/agenda/assistant/AssistantService.java:140), [`PromptBuilder.java`](backend/src/main/java/com/agenda/assistant/PromptBuilder.java).

**Status** — `[x] done`

---

### 3. Passe 1 — extraction des mentions de projets

**Intent** : séparer « de quels projets parle-t-il ? » du « que change-t-on ? » pour qu'un message multi-projets soit découpé de façon fiable.

**Expected Outcomes**
- Nouveau record + schéma JSON de sortie de la passe 1 : liste de `{mention, excerpt, suggestedTopicId, relation?}` (la relation sert aux fusions, ex. « ABR fait maintenant partie de ats-client »), plus l'indicateur « question / aucune modification ».
- Prompt dédié et court (rôle unique : identifier tous les projets, y compris nouveaux, avec l'extrait propre à chacun ; ne pas développer les sigles ; ne rien inventer).
- Les mentions passent par [`TopicResolver.resolve`](backend/src/main/java/com/agenda/assistant/TopicResolver.java:32) inchangé en logique : existant / création / ambigu → clarification via le mécanisme actuel.
- Les questions (« Je fais quoi ? ») ne déclenchent aucune modification.

**Todo List**
1. Définir les records et le schéma de la passe 1 (à côté de [`Interpretation`](backend/src/main/java/com/agenda/assistant/Interpretation.java)).
2. Écrire le prompt de la passe 1 avec exemples multi-projets (dont un cas de type ABR + ats-client) en français, et réutiliser `PromptBuilder.context` (projets, noms nommés dans le message, calendrier).
3. Intégrer la passe 1 dans `AssistantService.send` : résolution de chaque mention, déduplication par projet (une seule action par projet, extraits fusionnés au lieu de rejetés), gestion des ambiguïtés (réutiliser `Clarification`).
4. Adapter la clarification : l'état en attente doit contenir les mentions restantes avec leur extrait (au lieu des `Action` complètes), pour que la passe 2 s'exécute après la réponse de l'utilisateur.
5. Tests (`AssistantServiceTest`) avec LLM mocké : deux projets existants, un existant + un nouveau, un ambigu + un clair, question pure.

**Relevant Context**
- [`AssistantService.send`](backend/src/main/java/com/agenda/assistant/AssistantService.java:78), [`Clarification.java`](backend/src/main/java/com/agenda/assistant/Clarification.java), `ChatMessage.pending` (JSON), [`OfflineInterpreter`](backend/src/main/java/com/agenda/assistant/OfflineInterpreter.java) (repli, doit produire le même type de sortie).

**Status** — `[x] done`

---

### 4. Passe 2 — opérations explicites par projet (modification complète de l'état)

**Intent** : donner au LLM le pouvoir de modifier réellement les données du projet visé, avec un contrat explicite (changer / effacer / ne pas toucher), validé et appliqué par le code.

**Expected Outcomes**
- Appel par projet recevant : la fiche complète du projet (ou « nouveau »), son extrait, le calendrier, la conversation récente pertinente.
- Sortie structurée : opération (`UPDATE`, `COMPLETE`, `POSTPONE`, `REOPEN`, `RENAME`, `DELETE`, `MERGE_INTO`) et, pour chaque champ modifiable (titre, résumé, prochaine étape, état, attente, date de réveil, échéance, priorité, effort, alias), une instruction `UNCHANGED` / `SET(valeur)` / `CLEAR`. Aucun nouveau champ dans `Topic`.
- `TopicUpdater` applique `SET`/`CLEAR` (ex. « plus d'échéance », « je n'attends plus Paul », « ce n'est plus urgent », « renomme ABR en ABR-v2 », « ats-client = aussi appelé ATS »), avec validation (dates parsées, enums, cohérence état/attente/réveil) et description lisible dans `Change` (`detail`).
- `RENAME` met à jour le titre et conserve l'ancien nom comme alias ; `ADD_ALIAS`/retrait d'alias supportés.
- `DELETE` et `MERGE_INTO` ne s'exécutent **jamais** directement : ils produisent une demande de confirmation (sous-tâche 5).
- La passe 2 ne voit que le projet concerné (aucune contamination entre projets).

**Todo List**
1. Définir records + schéma JSON de la passe 2 (tri-état par champ ; décider s'il faut `Optional`/enum plutôt que `null`, car `null` est ambigu avec « ne pas toucher »).
2. Étendre `Topic`/`TopicService` au besoin pour les alias (retrait) et le renommage atomique ; réutiliser `TopicPatch` si possible ([`TopicService.update`](backend/src/main/java/com/agenda/topic/TopicService.java)).
3. Étendre [`TopicUpdater`](backend/src/main/java/com/agenda/assistant/TopicUpdater.java) (logique pure, testée unitairement) : SET/CLEAR par champ, cohérence état ↔ `waitingOn` ↔ `wakeUpAt`, `REOPEN`, `RENAME`.
4. Étendre `Change.Kind` ([`Change`](backend/src/main/java/com/agenda/assistant/Change.java)) et l'affichage front (`changeVerb`) pour RENAMED, CLEARED, etc.
5. Écrire le prompt de la passe 2 (exemples de corrections : changement de périmètre → réécriture du résumé/prochaine étape, retrait d'échéance, changement d'état, renommage).
6. Tests : `TopicUpdaterTest` (tous les SET/CLEAR, cas invalides ignorés) et `AssistantServiceTest` (pipeline complet avec LLM mocké pour les passes 1 et 2).
7. Conserver la note ajoutée à chaque mise à jour (`Note` avec l'extrait), comme aujourd'hui.

**Relevant Context**
- [`Topic.java`](backend/src/main/java/com/agenda/topic/Topic.java), [`TopicUpdater.java`](backend/src/main/java/com/agenda/assistant/TopicUpdater.java), [`TopicService.java`](backend/src/main/java/com/agenda/topic/TopicService.java), `TopicPatch`, [`Enums`](backend/src/main/java/com/agenda/assistant/Enums.java), tests [`TopicUpdaterTest`](backend/src/test/java/com/agenda/assistant/TopicUpdaterTest.java).

**Status** — `[x] done`

---

### 5. Confirmation des actions destructives (supprimer / fusionner)

**Intent** : rien n'est supprimé ni fusionné sans accord explicite de l'utilisateur.

**Expected Outcomes**
- Une demande `DELETE` ou `MERGE_INTO` crée un message assistant avec options **Confirmer / Annuler** (même mécanisme `pending` que la clarification, avec un type distinct de question).
- Confirmer exécute l'opération en transaction ; Annuler efface l'attente sans rien modifier.
- Fusion : le projet source disparaît, ses notes sont rattachées à la cible, ses noms deviennent alias de la cible ; résumé de la fusion dans `Change`.
- Les réponses tapées (« oui », « confirme », « annule ») sont reconnues comme les réponses de clarification actuelles ([`matchOption`](backend/src/main/java/com/agenda/assistant/AssistantService.java:232)).

**Todo List**
1. Généraliser `Clarification` (ou ajouter un type de demande en attente) pour porter une opération destructive à confirmer.
2. Ajouter dans `TopicService` les opérations de fusion (déplacer notes, fusionner alias, supprimer la source) et réutiliser `delete`.
3. Gérer la confirmation dans `AssistantService` (`answer`, `matchOption`) et l'endpoint existant `/clarify`.
4. Afficher dans le front les boutons Confirmer / Annuler (réutiliser le rendu des options de [`AssistantPanel.vue`](frontend/src/components/AssistantPanel.vue:108)).
5. Tests : confirmation, annulation, fusion avec notes, texte libre « oui/non ».

**Relevant Context**
- [`Clarification.java`](backend/src/main/java/com/agenda/assistant/Clarification.java), [`ChatMessageDto`](backend/src/main/java/com/agenda/assistant/ChatMessageDto.java), [`ChatMessage`](backend/src/main/java/com/agenda/assistant/ChatMessage.java), `NoteRepository`.

**Status** — `[x] done`

---

### 6. Passe 3 — réponse finale streamée + événements de progression côté backend

**Intent** : produire la réponse après application des changements, en streamant thinking et tokens, et exposer le tout en SSE.

**Expected Outcomes**
- Après application, un appel Spring AI `stream()` génère la réponse (texte libre, tutoiement, résumé des changements réels + prochaine tâche si utile) — la réponse reflète ce qui a vraiment été fait, pas ce que le LLM « croyait » faire.
- Thinking activé quand le modèle le supporte (`enableThinking`), ignoré sinon ; thinking et contenu sont émis séparément.
- Endpoint SSE (ex. `POST /api/assistant/messages/stream`, `text/event-stream`) émettant : `step` (« Je cherche les projets… », « Mise à jour de ABR… »), `thinking`, `token`, `done` (le `AssistantTurn` final avec les messages persistés + dashboard), `error`.
- Le message assistant est persisté seulement une fois la réponse complète ; la réflexion n'est pas persistée.
- Repli hors-ligne : si le LLM est indisponible, `OfflineInterpreter` + réponse fixe, émis via le même flux (`done`).
- Les endpoints non streamés actuels (`POST /messages`, `/clarify`) continuent de fonctionner.

**Todo List**
1. Choisir le mécanisme SSE sous Spring MVC (`SseEmitter` ou `Flux` retourné) et l'exécution hors thread de requête ; l'appel LLM reste hors transaction (comme [`AssistantService`](backend/src/main/java/com/agenda/assistant/AssistantService.java:40)).
2. Définir les événements (records) et un mécanisme de rappel (callback/sink) passé à `AssistantService` pour émettre `step`/`thinking`/`token`.
3. Implémenter la passe 3 (prompt court, fournit la liste des `Change` appliqués) avec `stream()` et séparation thinking/contenu.
4. Gérer erreurs, annulation client (déconnexion) et timeouts ; propager `error` proprement.
5. Étendre [`AssistantController`](backend/src/main/java/com/agenda/assistant/AssistantController.java) avec l'endpoint streamé ; garder la validation `@NotBlank/@Size`.
6. Tests : émission ordonnée des événements avec modèle mocké (avec et sans thinking), erreur, repli hors-ligne.

**Relevant Context**
- Docs Spring AI 2.0 : `chatModel.stream(new Prompt(..., OllamaChatOptions.builder().enableThinking().build()))`, thinking dans `getResult().getMetadata().get("thinking")`.
- [`AssistantController.java`](backend/src/main/java/com/agenda/assistant/AssistantController.java), [`AssistantTurn`](backend/src/main/java/com/agenda/assistant/AssistantTurn.java).

**Status** — `[x] done`

---

### 7. Frontend — consommation du flux SSE et affichage

**Intent** : afficher en direct progression, réflexion repliable et réponse qui s'écrit.

**Expected Outcomes**
- `api.js` expose un lecteur de flux (POST + `fetch` + `ReadableStream`, parsing SSE) ; l'API REST non streamée reste utilisable.
- [`App.vue`](frontend/src/App.vue:86) : `send` consomme le flux ; le message utilisateur apparaît immédiatement ; un message assistant « en cours » reçoit étapes, thinking et tokens ; `done` remplace par les messages persistés et met à jour le dashboard.
- [`AssistantPanel.vue`](frontend/src/components/AssistantPanel.vue) : liste d'étapes de progression, bloc « Réflexion » repliable (replié par défaut, absent si pas de thinking), texte de réponse incrémental, défilement automatique ; l'envoi reste bloqué pendant le streaming.
- Erreurs réseau/serveur affichées de façon lisible ; clarification/confirmation continuent d'utiliser les endpoints existants.

**Todo List**
1. Ajouter dans [`api.js`](frontend/src/api.js) une fonction de lecture SSE par POST avec callbacks par type d'événement.
2. Modifier l'état de `App.vue` (message en cours, étapes, thinking, tokens) à la place du simple booléen `thinking`.
3. Mettre à jour `AssistantPanel.vue` (rendu des étapes, bloc réflexion repliable, texte streamé, libellés des nouveaux types de `Change`).
4. Vérifier le proxy de dev Vite pour SSE (pas de buffering) et le build (`dist/`, packaging).
5. Test manuel : message multi-projets, correction/effacement de champ, renommage, suppression avec confirmation, fusion, LLM indisponible, modèle sans thinking.

**Relevant Context**
- [`frontend/src/api.js`](frontend/src/api.js), [`App.vue`](frontend/src/App.vue), [`AssistantPanel.vue`](frontend/src/components/AssistantPanel.vue), configuration Vite (`frontend/vite.config.*`).

**Status** — `[x] done`

---

### 8. Nettoyage, documentation et validation de bout en bout

**Intent** : retirer le code mort, documenter la nouvelle architecture et valider l'ensemble.

**Expected Outcomes**
- Ancien prompt monolithique et ancien schéma retirés s'ils ne servent plus ; `OfflineInterpreter` aligné sur les nouveaux types.
- [`ARCHITECTURE.md`](ARCHITECTURE.md) et [`README.md`](README.md) décrivent Spring AI, les 3 passes, les opérations disponibles, la confirmation et le streaming SSE.
- Tests backend (`mvn test`) et build frontend verts.

**Todo List**
1. Supprimer le code devenu inutile (ancienne `Interpretation`/`Action`/`SCHEMA` si remplacés).
2. Mettre à jour la documentation (flux, événements SSE, propriétés).
3. Exécuter l'ensemble des tests backend et le build frontend ; corriger les régressions.
4. Revue finale avec l'utilisateur sur des messages réels (dont ABR + ats-client) — **reste à faire manuellement** (voir notes de la sous-tâche 8).

**Relevant Context**
- [`ARCHITECTURE.md`](ARCHITECTURE.md), [`README.md`](README.md), [`agenda-copilot-plan.md`](agenda-copilot-plan.md).

**Status** — `[x] done`

---

## Notes pour les sous-tâches suivantes

### Sous-tâche 1 — Migration vers Spring AI (terminée)
- **Version retenue : Spring AI `2.1.0`** (`spring-ai-bom` importé dans `dependencyManagement`, propriété `spring-ai.version` dans [`pom.xml`](backend/pom.xml)). Elle se résout avec Spring Boot 4.2.0 / Spring Framework 7.1.0 / Jackson 3 (`tools.jackson`) sans conflit ; `mvn test` vert (57 tests). Seul artefact ajouté : `spring-ai-ollama` (pas le starter : pas d'autoconfiguration `spring.ai.ollama.*`, `agenda.ollama.*` reste la seule configuration).
- **`LlmGateway`** ([`LlmGateway.java`](backend/src/main/java/com/agenda/llm/LlmGateway.java)) remplace `OllamaClient` (supprimé) avec la même API publique : `Message` (system/user/assistant), `Status`, `selectModel`, `selectedModel`, `status`, `chat(messages, schema, type)` et `pickModel` (statique, testé). `LlmUnavailableException` est conservée (toute `RuntimeException`, y compris JSON hors schéma, est convertie).
- Construction : `OllamaApi` (RestClient avec connect 3 s / read = `agenda.ollama.timeout`) + `OllamaChatModel` créés dans le constructeur ; **`RetryTemplate` à 0 nouvelle tentative** (le défaut de Spring AI réessaie avec délai, ce qui retarderait le repli hors-ligne). Liste des modèles via `OllamaApi.listModels()` (`/api/tags`).
- Options par appel (`OllamaChatOptions`) : `model` (choisi dynamiquement), `temperature` 0, `numCtx`, `keepAlive`, `outputSchema(schema.toString())` — vérifié par un test HTTP local (le corps `/api/chat` contient `format`, `keep_alive`, `num_ctx`, `temperature`).
- Pour la sous-tâche 6 (streaming) : réutiliser `LlmGateway.chatModel` (`OllamaChatModel.stream(Prompt)` → `Flux<ChatResponse>`, `enableThinking()` / `thinkOption`, thinking dans `getMetadata().get("thinking")`). `OllamaChatOptions.builder()` a des méthodes génériques (`AbstractBuilder<B>`) : appeler les setters sur une variable `builder` plutôt qu'en chaîne.
- `PromptBuilder.Message` référence maintenant `LlmGateway.Message` ; les tests mockent `@MockitoBean LlmGateway`.
- Packaging `jpackage` : aucun changement (pas de liste de modules explicite dans `package.sh`/`package.ps1`) ; non exécuté ici.
- **Environnement** : `mvn test` exige un JDK 25 (le `java` par défaut est 21) : `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home mvn test`.

### Sous-tâche 2 — Compréhension multi-projets (terminée)
- **Conclusion : aucune cause déterministe dans `Names`/`TopicResolver`/`AssistantService.execute` pour « ABR + ats-client ».** Vérifié par tests (76 tests verts, JDK 25) :
  - [`NamesTest`](backend/src/test/java/com/agenda/assistant/NamesTest.java) (nouveau) : `ats-client` ≡ `ats client` ≡ `ATS-Client` ≡ `ats_client` (1.0), `atsclient` ≥ SURE, `ats` seul → 0.88 (sous-ensemble de mots), `ABR` vs `ats-client` < MAYBE, `appearsIn` détecte `ats-client` dans une phrase.
  - [`TopicResolverTest.SeveralProjectsInOneMessage`](backend/src/test/java/com/agenda/assistant/TopicResolverTest.java) : variantes d'orthographe de chaque nom → son projet ; alias indépendants ; un mauvais `topicId` du modèle ne l'emporte jamais sur un nom exact ; `ats-client` nouveau + `ABR` existant → `Create` (ou question si le modèle suggère ABR) ; une mention contenant les deux noms (« ABR et ats-client ») → `Ambiguous` avec les deux candidats (jamais de fusion silencieuse) ; deux noms détectés dans la même phrase par `mentionedIn` ; sigles proches (`ABR` nouveau vs `ABC` existant) → question, jamais auto-fusionnés.
  - [`AssistantServiceTest`](backend/src/test/java/com/agenda/assistant/AssistantServiceTest.java) (LLM mocké) : ABR + ats-client existants avec ids intervertis et orthographes variées → chaque projet reçoit sa propre note ; existant + nouveau ; ats-client « reconnu » à tort comme ABR → question posée, l'autre projet est quand même mis à jour, ABR reste intact ; repli hors-ligne.
- **Seule faille déterministe trouvée et corrigée (mode hors-ligne uniquement)** : [`OfflineInterpreter`](backend/src/main/java/com/agenda/assistant/OfflineInterpreter.java) ne reconnaissait comme en-tête que `MAJUSCULES - …` ; une ligne `ats-client : …` (minuscules) était donc absorbée par l'en-tête précédent (`ABR`), mélangeant les deux projets. `headerBlocks(message, topics)` accepte maintenant aussi, en début de ligne, le nom ou alias d'un projet **connu** (insensible à la casse) suivi de `-`/`:` ; un mot minuscule inconnu (« bref : … ») n'est pas un en-tête. Le titre retenu est celui du projet existant.
- **Cause probable de l'échec observé : côté LLM/prompt** (non reproductible hors modèle). Hypothèses : (1) le modèle ne renvoie qu'une action au lieu de deux, ou fusionne les deux noms dans un seul `project` (→ question de clarification correcte côté code) ; (2) il attribue le `topicId` de l'un à l'autre (le code corrige déjà : nom exact prioritaire) ; (3) un seul prompt géant avec ~12 champs par action dégrade les petits modèles sur les messages longs. À traiter par les passes 1-2 (extraction des mentions puis un appel par projet).
- **Points d'attention pour les sous-tâches 3-4 (observés, non modifiés)** :
  - `AssistantService.execute` ignore silencieusement une 2ᵉ action sur un même projet (`touched`) : la sous-tâche 3 doit fusionner les extraits au lieu de les perdre.
  - `AssistantService.answer`, après une clarification, re-résout l'action suivante : si elle est devenue non ambiguë (alias appris entre-temps), `candidates` est vide et seule l'option « Nouveau projet » est proposée au lieu d'appliquer directement au projet résolu. Cas rare ; à corriger lors du remaniement de l'état en attente (sous-tâche 3, point 4).
  - Un nouveau projet prend `Names.title` : majuscule initiale forcée (`ats-client` → `Ats-client`). Cosmétique, laissé tel quel.
  - Seuils `SURE` 0.85 / `MAYBE` 0.6 inchangés : aucun cas testé ne justifie de les modifier.
  - Cas de test réutilisables pour 3-4 : `TopicResolverTest.SeveralProjectsInOneMessage` et les 4 nouveaux tests `AssistantServiceTest` (`abrAndHyphenatedAtsClient…`, `existingAbrAndNewAtsClient…`, `modelPointingAtsClientAtAbr…`, `withoutOllamaAbrAndAtsClient…`).

### Sous-tâche 3 — Passe 1 (terminée)

- **Nouveaux fichiers** :
  - [`Extraction.java`](backend/src/main/java/com/agenda/assistant/Extraction.java) : record `Extraction(boolean question, List<Mention> mentions)` + record `Mention(mention, excerpt, suggestedTopicId, relation)` + schéma JSON `Extraction.SCHEMA`. Le champ `relation` ("MERGE_INTO:<nom>") est présent pour préparer les fusions (sous-tâche 5) mais ignoré à ce stade.
  - [`Pass1PromptBuilder.java`](backend/src/main/java/com/agenda/assistant/Pass1PromptBuilder.java) : prompt court, rôle unique = extraire les projets + extraits. Réutilise `PromptBuilder.context(...)` (PROJETS, CALENDRIER, projets nommés). Deux exemples multi-projets dont ABR + ats-client.

- **`AssistantService` modifié** :
  - `pass1Schema` (champ, pré-calculé dans le constructeur).
  - `send()` : appel `ollama.chat(pass1Prompt, pass1Schema, Extraction.class)` → `interpretFromExtraction(text, extraction, known)`. Si la passe 1 lève `LlmUnavailableException`, repli immédiat sur `OfflineInterpreter` (comportement inchangé).
  - `interpretFromExtraction(message, extraction, known)` : construit un `Interpretation` depuis l'`Extraction` **sans deuxième appel LLM** quand des mentions sont présentes. Fusionne les extraits en utilisant `" ; "` quand deux mentions résolvent au même projet (clé de déduplication : `resolvedKey` → `"id:<id>"` si l'id suggéré correspond au nom par similarité ≥ MAYBE, sinon `"mention:<nom normalisé>"`). Chaque mention devient `Action.note(mention, suggestedTopicId, excerpt)`.
  - Cas spéciaux : `question=true` ou `mentions.isEmpty()` → repli vers le prompt principal `Interpretation` (deuxième appel LLM), préservant la réponse pour les questions.

- **`Clarification` / état en attente** : aucune modification structurelle. `Clarification.actions` porte déjà les mentions restantes via `Action.note(mention, suggestedTopicId, excerpt)`, ce qui contient toutes les informations nécessaires pour que `answer()` continue à fonctionner. **Ce que la sous-tâche 4 doit remplacer** : `List<Action>` dans `Clarification` sera remplacé par `List<Mention>` (ou équivalent) pour que la passe 2 reçoive les mentions brutes et puisse appliquer SET/CLEAR/UNCHANGED sur chaque champ.

- **Tests** (80 verts, JDK 25) : tous les anciens tests migrés pour utiliser `pass1Returns(Mention...)` / `pass1IsQuestion(...)` / `pass1ReturnsEmpty(...)` au lieu de `llmUnderstands(...)`. Nouveaux tests dédiés passe 1 : fusion de deux mentions du même projet (`twoMentionsOfSameProjectAreMergedIntoOneNoteWithCombinedExcerpt`), ambiguïté + projet clair dans le même message (`ambiguousMentionWithClearOtherProjectStillUpdatesTheClearOne`), repli sur le prompt principal quand la passe 1 est vide ou question.

- **Comportement intérimaire** (à corriger en sous-tâche 4) : pass 1 produit toujours `NOTE` (pas `COMPLETE`/`POSTPONE`), donc un projet terminé mentionné dans le message est **rouvert** (REOPENED) au lieu d'être ignoré. Documenté et testé (`notingAnAlreadyDoneProjectReopensIt_pass1InterimBehavior`). La sous-tâche 4 (Pass 2) rétablira la détection de kind par projet.

- **`OfflineInterpreter`** : inchangé. Retourne directement une `Interpretation` (court-circuit de la passe 1) quand `LlmUnavailableException` est levée au niveau de la passe 1.

### Sous-tâche 5 — Confirmation des actions destructives (terminée)

- **État en attente généralisé** : [`Clarification`](backend/src/main/java/com/agenda/assistant/Clarification.java) porte maintenant `requests` (liste de `DestructiveRequest`) en plus de `mentions`. `confirming()` = plus aucune mention à trancher et au moins une demande ; `Clarification.confirmation(requests)` produit les options **Confirmer (index 0) / Annuler (index 1)**. `question()` formule la confirmation (suppression : notes supprimées aussi ; fusion : notes déplacées, noms en alias de la cible, source supprimée). Aucun changement de schéma SQL (le JSON `pending` accepte l'ancien format : `requests` absent → liste vide).
- **Ordre des questions** : si un message contient à la fois un projet douteux et une suppression / fusion, la question de projet est posée d'abord ; les demandes voyagent dans `Clarification.requests` et sont proposées à confirmation quand les mentions sont épuisées (`finish`). Plusieurs demandes sont confirmées **une à la fois** (la réponse à la première pose la suivante dans le même message).
- **Fusion sans cible reconnue** : décision — elle n'est pas confirmable (on ne fusionne pas « dans rien ») ; l'agent répond « Je n'ai pas trouvé dans quel projet fusionner « X » : dis-moi son nom. Rien n'a été fusionné. » et aucun état en attente n'est créé. Une suppression/fusion sur un projet inconnu ne crée toujours rien.
- **`TopicService.merge(sourceId, targetId)`** ([`TopicService.java`](backend/src/main/java/com/agenda/topic/TopicService.java), résultat [`MergeResult`](backend/src/main/java/com/agenda/topic/MergeResult.java)) : `@Transactional` ; notes déplacées par `NoteRepository.moveNotes` (UPDATE JPQL, `flushAutomatically`), titre + alias de la source ajoutés comme alias de la cible (comparaison insensible à la casse, jamais de doublon), source supprimée ; refuse source = cible (400). La suppression réutilise `TopicService.delete` (notes + projet). `AssistantService` appelle ces méthodes dans sa `TransactionTemplate` : elles rejoignent la transaction (tout ou rien). `AssistantService` reçoit `TopicService` en dépendance.
- **Confirmer / Annuler** : `AssistantService.answer` détecte une confirmation (`confirming()`), puis `confirm(...)` exécute (option 0) ou abandonne (option 1) **la première demande**, vide l'attente, et pose la confirmation suivante s'il en reste. À l'exécution, l'existence de la source (et de la cible) est revérifiée : si elle a disparu, message « n'existe plus… je n'ai rien changé ». Nouveaux `Change.Kind` : `MERGED` (porte l'id de la **cible**, détail : notes déplacées + alias ajoutés) et `DELETED` (`topicId` null, le projet n'existe plus).
- **Réponses tapées** : `matchOption` délègue à `matchConfirmation` pour une confirmation — texte normalisé de ≤ 4 mots dont le premier mot (ou la phrase entière) est `oui / confirme / confirmer / ok / okay / yes / ouais / go / d'accord / vas-y / parfait / exact…` → Confirmer ; `non / annule / annuler / no / nope / stop / laisse tomber / surtout pas…` → Annuler (le « non » l'emporte). Toute autre phrase n'est pas une réponse : elle est traitée comme un **nouveau message** et la demande en attente est abandonnée (même comportement que pour une clarification).
- **Endpoints** : aucun nouveau ; `POST /api/assistant/messages/{id}/clarify {option}` sert aussi à Confirmer/Annuler (option invalide → 400, plus d'attente → 409).
- **Intérimaire retiré** : `AssistantService.notice(...)` (« Je n'ai rien supprimé… pas encore disponible ») et le champ `AssistantTurn.requests` (+ `Outcome`) sont supprimés : la demande vit désormais dans le message de confirmation (`ChatMessageDto.options`). `AssistantTurn` = `(messages, dashboard)`.
- **Frontend** ([`AssistantPanel.vue`](frontend/src/components/AssistantPanel.vue)) : les boutons Confirmer / Annuler sont les **options existantes** (`Confirmer` prend le style « projet existant » car son `topicId` est non nul, `Annuler` le style neutre) ; ajouts : libellés `MERGED` « Fusionné » et `DELETED` « Supprimé », et un changement sans `topicId` (projet supprimé) n'est plus un bouton cliquable. `App.vue` inchangé (`choose` appelle déjà `/clarify`). Build Vite vérifié (sortie dans un dossier temporaire ; `backend/src/main/resources/static` non régénéré).
- **Tests** (132 verts, JDK 25) : `AssistantServiceTest` — suppression → question sans rien modifier ; confirmer une suppression (notes de l'autre projet intactes, `DELETED`, plus de double confirmation) ; annuler ; fusion → question avec cible résolue en base ; confirmer une fusion avec notes (notes déplacées, alias sans doublon de casse, source supprimée, l'ancien nom reconnaît la cible) ; annuler une fusion ; fusion vers un projet inconnu ; réponses tapées oui/confirme/ok vas-y/d'accord et non/annule/non merci/laisse tomber ; autre texte = nouveau message ; plusieurs demandes en séquence ; confirmation après question de projet ; projet disparu entre-temps ; option invalide.
- **Pour la sous-tâche 6 (streaming)** : `send` / `clarify` retournent un `AssistantTurn(messages, dashboard)` ; la confirmation passe par les mêmes endpoints non streamés. `execute`/`finish`/`confirm` construisent le texte de réponse avec `say(...)` ; la passe 3 pourra le remplacer par une réponse générée à partir des `Change` réels.
- **Limites connues** : pas de modification de l'écran de détail si le projet ouvert est supprimé via la conversation (l'utilisateur ferme l'overlay) ; `DestructiveRequest.excerpt` n'est pas utilisé à l'affichage.

### Sous-tâche 6 — Passe 3 + SSE backend (terminée)

**Contrat SSE pour le frontend (sous-tâche 7)**

`POST /api/assistant/messages/stream` — corps JSON `{"content": "..."}` (même validation que `POST /messages` : vide → 400 JSON classique, > 10 000 car. → 400). Réponse `200 text/event-stream;charset=UTF-8`. Utiliser `fetch` + `ReadableStream` (un `EventSource` ne fait pas de POST). Chaque événement est `event: <nom>\ndata: <JSON sur une ligne>\n\n` (le JSON ne contient jamais de saut de ligne brut).

| `event:` | `data:` (JSON) | Quand / sens |
|---|---|---|
| `step` | `{"text":"Analyse de « ABR »…"}` | Étape de progression lisible. Textes émis : « Je cherche les projets dont tu parles… » (toujours), « Analyse de « X »… » (une par projet certain, passe 2), « Ollama est indisponible : je passe en mode hors-ligne. » (repli), « J'applique les changements… » (si le plan a des projets), « Je rédige la réponse… » (juste avant la passe 3), « Je prends ta réponse en compte… » (réponse tapée à une question en suspens). |
| `thinking` | `{"text":"<fragment>"}` | Fragment de réflexion du modèle, à **concaténer**. Facultatif : absent si le modèle ne réfléchit pas. Jamais persisté, jamais dans `done`. |
| `token` | `{"text":"<fragment>"}` | Fragment de la réponse, à **concaténer**. Les espaces/retours à la ligne en tête de réponse sont supprimés. |
| `done` | `{"messages":[ChatMessageDto…],"dashboard":DashboardDto}` | Un `AssistantTurn` (identique à la réponse de `POST /messages`) : le message utilisateur et le message assistant **persistés** (avec `changes` et `options` Confirmer/Annuler ou projets). **Fait foi** : remplacer le message « en cours » par ces messages et mettre à jour le dashboard. Dernier événement. |
| `error` | `{"message":"<texte>"}` | Échec inattendu (base, bug…) : le flux s'arrête, rien d'autre ne suit. Un LLM indisponible n'est **pas** une erreur (repli hors-ligne → `done`). |

Ordre garanti : `step`* → (`thinking`* → `token`*, ou `token` seul) → `done` | `error`. Les `thinking` précèdent tous les `token` (le modèle réfléchit avant de répondre). Cas de figure :
- **Réponse générée** (message simple, ou question « je fais quoi ? ») : `step`… `step "Je rédige la réponse…"`, `thinking`*, `token`*, `done`.
- **Question du code** (clarification de projet ou Confirmer / Annuler), **réponse tapée à une question**, **hors-ligne** : pas de passe 3 ; le texte du code est émis en **un seul `token`** puis `done` (le frontend peut donc toujours afficher « tokens concaténés » sans cas particulier). Les boutons (`options`) n'arrivent que dans `done`.
- **Échec du modèle pendant la passe 3** (injoignable, coupé, réponse vide) : les changements restent appliqués ; si aucun token n'avait été émis, le texte du code est émis en un `token` ; s'il y avait déjà un texte partiel, rien n'est ajouté. Dans tous les cas `done.messages[last].content` est la réponse **complète et définitive** (texte du code en cas d'échec) : **toujours l'utiliser à la place du texte accumulé**.
- Les endpoints non streamés (`POST /messages`, `/clarify`) restent inchangés : `send` ne fait jamais de passe 3 (texte du code). `clarify` (boutons) passe toujours par l'endpoint non streamé.

**Implémentation**
- **Événements** : [`AssistantEvent`](backend/src/main/java/com/agenda/assistant/AssistantEvent.java) (interface scellée `Step` / `Thinking` / `Token` / `Done` / `Error`, avec `name()` = nom SSE et `payload()` = objet sérialisé en JSON). Le « callback » est un simple `Consumer<AssistantEvent>` passé à `AssistantService.stream(content, events)` (qui émet `step`/`thinking`/`token` et retourne l'`AssistantTurn`) ; `send(content)` appelle le même `converse(...)` avec un consommateur nul, donc **un seul code pour les deux modes**. `done`/`error` sont émis par l'appelant.
- **`AssistantService`** : `execute` ne persiste plus ; il retourne `Applied(changes, text, pending, compose)` (changements réels, texte du code, attente éventuelle, et `compose` = « la réponse peut être rédigée par le LLM » = pas de question en suspens et pas d'avis du code). `persist(applied, text)` enregistre le message. Mode non streamé : `execute` + `persist` dans **la même transaction** (comportement inchangé). Mode streamé : `execute` (transaction 1, changements committés) → passe 3 hors transaction → `persist` (transaction 2) **une fois la réponse complète**. `compose` recharge les projets après application pour que `PROCHAINE TÂCHE` / `PRIORITÉS` reflètent l'état réel.
- **Passe 3** : [`Pass3PromptBuilder`](backend/src/main/java/com/agenda/assistant/Pass3PromptBuilder.java) — système court (tutoiement, 1-3 phrases, « base-toi uniquement sur CHANGEMENTS APPLIQUÉS », liste vide = « rien n'a été modifié », question → PRIORITÉS/HORAIRE, prochaine tâche si utile) + contexte (`PromptBuilder.context` après changements) + section `CHANGEMENTS APPLIQUÉS` (`titre : KIND — detail` pour chaque `Change`) + conversation récente. Pour une question pure, le brouillon `Interpretation.reply` du prompt principal n'est pas repris : la passe 3 répond avec le contexte.
- **`LlmGateway.stream(messages)`** → `Flux<LlmGateway.Chunk(thinking, content)>` (chaînes jamais nulles, chunks vides filtrés). Options : modèle choisi, `temperature` 0.3 (texte libre ; les appels structurés restent à 0), `numCtx`, `keepAlive`, **`enableThinking()`**. Le thinking vient de `AssistantMessage.getMetadata().get("thinking")` (repli : métadonnées de la génération) — vérifié par test HTTP local (NDJSON avec `message.thinking`). **Détection du support** : si Ollama refuse la requête avant le premier morceau (HTTP 400 / message contenant « think », ex. « … does not support thinking »), la requête est relancée **sans** thinking et le modèle est mémorisé (`withoutThinking`, jusqu'au redémarrage) pour ne plus le demander. Erreurs → `LlmUnavailableException` ; silence plus long que `agenda.ollama.timeout` → `Flux.timeout` → erreur (donc repli sur le texte du code). Aucune nouvelle tentative (`RetryTemplate` à 0, comme `chat`). Le streaming Spring AI utilise `WebClient` (spring-webflux est déjà transitif via `spring-ai-ollama` ; pas de reactor-netty : connecteur JDK).
- **SSE** : [`AssistantController`](backend/src/main/java/com/agenda/assistant/AssistantController.java) (`@PostMapping("/stream")`, `produces = text/event-stream;charset=UTF-8`, `@Valid`) → [`AssistantStreamer`](backend/src/main/java/com/agenda/assistant/AssistantStreamer.java) : `SseEmitter` (délai global **10 min**), traitement sur un **thread virtuel** (le thread de requête est libéré ; le LLM reste hors transaction), `blockLast()` sur le `Flux` dans ce thread.
- **Déconnexion / délai** : `onCompletion`/`onTimeout`/`onError` de l'emitter lèvent un drapeau ; l'écriture suivante (ou un `IOException`) lève [`StreamAbortedException`](backend/src/main/java/com/agenda/assistant/StreamAbortedException.java), qui remonte par le `Flux` (annule la génération Ollama) puis arrête le traitement. Si c'est **avant** l'application → rien n'est modifié (le message utilisateur reste dans l'historique, sans réponse). Si c'est **après** (pendant la passe 3) → le message assistant est quand même enregistré avec le texte du code (jamais un texte partiel) pour garder la conversation cohérente. Limite : la déconnexion n'est détectée qu'à la prochaine écriture (pas de heartbeat) ; un appel LLM silencieux de plusieurs secondes continue donc jusqu'à son terme.
- **Hors-ligne** : si la passe 1 lève `LlmUnavailableException` → `step` « mode hors-ligne », `OfflineInterpreter`, application, texte fixe émis en un `token`, `done`. **La passe 3 n'est pas tentée** (Ollama vient de répondre « indisponible »). Si Ollama tombe seulement pendant la passe 2, chaque projet retombe sur une simple note (comportement existant) et la passe 3 échoue → texte du code.
- **Décisions** : (1) pas de `Clarify` streamé (texte du code, aucun LLM). (2) `Applied.compose` est faux dès qu'il y a une question ou un avis de fusion non résolue, pour que ces textes ne soient jamais reformulés. (3) pas de nouveau champ ni de changement de schéma SQL.

**Tests** (153 verts, JDK 25)
- [`AssistantStreamingTest`](backend/src/test/java/com/agenda/assistant/AssistantStreamingTest.java) (14, `LlmGateway` mocké) : ordre exact des événements avec thinking (steps → thinking → tokens, réflexion absente de la base, espaces de tête supprimés) et sans thinking ; le prompt de la passe 3 liste `Zeta : CREATED` ; question pure ; `send` ne touche jamais `stream` ; clarification et réponse tapée = texte du code sans LLM ; échec avant tout token, en cours de flux, réponse vide, `stream()` non configuré (null) → texte du code ; hors-ligne (aucun appel `stream`) ; déconnexion avant application (rien modifié) et pendant la réponse (conversation cohérente).
- [`AssistantStreamControllerTest`](backend/src/test/java/com/agenda/assistant/AssistantStreamControllerTest.java) (4, MockMvc asynchrone) : format SSE réel (`event:`/`data:`, JSON des payloads, `done` avec messages + dashboard), événement `error`, hors-ligne via `done`, 400 sur contenu vide.
- [`LlmGatewayTest`](backend/src/test/java/com/agenda/llm/LlmGatewayTest.java) (+3, faux serveur Ollama NDJSON) : thinking/contenu séparés avec `think:true`/`stream:true` dans la requête ; modèle refusant le thinking (400) → relance sans `think` puis mémorisation ; Ollama injoignable → `LlmUnavailableException`.

**Pour la sous-tâche 7 (frontend)**
- Lire le flux avec `fetch(..., {method:'POST', headers:{'Content-Type':'application/json','Accept':'text/event-stream'}, body})` + `response.body.getReader()` + `TextDecoder('utf-8')` ; découper sur `\n\n`, lire les lignes `event:` / `data:` (`JSON.parse`). Une réponse HTTP non-2xx (400 validation) arrive comme du JSON classique, pas comme un flux.
- Ajouter le message utilisateur localement tout de suite ; au `done`, remplacer par `messages` (ids réels, `changes`, `options`) et `dashboard`. Sur `error` ou coupure réseau sans `done`, afficher une erreur lisible (et recharger l'historique : le message utilisateur est peut-être déjà enregistré, et le message assistant aussi si les changements ont été appliqués).
- Le proxy de dev Vite ne doit pas bufferiser (`/api` → backend : vérifier ; un `Content-Type: text/event-stream` n'est normalement pas bufferisé).
- Pas de test du thinking réel contre un vrai Ollama ici (aucun modèle appelé) : à vérifier manuellement avec un modèle qui réfléchit (ex. `qwen3`) et un qui ne réfléchit pas (ex. `qwen2.5`).

### Sous-tâche 8 — Nettoyage, documentation et validation (terminée)

- **Code mort** : vérifié par `grep` / imports inutilisés / méthodes à une seule occurrence ; **rien n'a été supprimé** car rien n'est devenu inutile. `PromptBuilder.SYSTEM`, `Interpretation` / `Action` / `SCHEMA` et `Operation.fromAction` servent encore au **repli question / aucune mention** (passe 1 `question=true`) et à `OfflineInterpreter` (qui alimente `Plan.of`). `PromptBuilder.context/calendar/conversation` sont partagés par les passes 1-3. Seuls les commentaires obsolètes ont été corrigés (Javadoc de `Interpretation`, `PromptBuilder`, `AssistantService`, commentaires d'aides dans `AssistantServiceTest`). Helpers de test (`TestTopics`, `pass1*`, `note`, `op`, `merge`) tous utilisés.
- **Documentation** : [`ARCHITECTURE.md`](ARCHITECTURE.md) (stack Spring AI, 3 passes, opérations tri-états, confirmation delete/merge, endpoints, événements SSE, frontend, propriétés `agenda.ollama.*`, JDK 25, liste des tests) et [`README.md`](README.md) (exemples d'usage, progression/réflexion, tests, JDK 25) mis à jour.
- **Validation (JDK 25)** : `mvn test` → 153 tests verts ; `npm test` → 7 verts ; `npx vite build --outDir /tmp/agenda-vite-out` OK (`backend/src/main/resources/static` non régénéré). L'« Aggregation Error » visible dans les logs de test est attendu (échec simulé du flux).
- **Limites connues** : (1) qualité des 3 prompts et thinking réel non testés contre un vrai Ollama ; (2) déconnexion du client détectée seulement à la prochaine écriture SSE (pas de heartbeat) ; (3) `clarify` (boutons) non streamé ; (4) le détail de projet ouvert n'est pas fermé si le projet est supprimé via la conversation ; (5) `DestructiveRequest.excerpt` n'est pas affiché ; (6) nom d'un nouveau projet = `Names.title` (majuscule initiale forcée) ; (7) `jpackage` / packaging non exécutés.
- **Tests manuels recommandés (vrai Ollama)** : « ABR attend Paul jusqu'à lundi, et pour ats-client j'ai fini les tests » (deux projets, deux notes distinctes) ; effacement (« plus d'échéance pour ABR », « je n'attends plus Paul ») ; renommage et alias ; « supprime KIT » puis Confirmer / Annuler / « oui » / « non » ; « ABR fait partie d'ats-client » (fusion) ; question « je fais quoi ? » (réponse streamée, aucune modification) ; modèle avec thinking (`qwen3`) → bloc Réflexion replié ; modèle sans thinking (`qwen2.5`) → bloc absent ; Ollama arrêté → mode hors-ligne ; fermer l'onglet en pleine réponse (conversation cohérente au rechargement).
