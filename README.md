# Agenda Copilot

**Ton agent administratif local.** Tu lui parles en langage naturel ; il comprend de quel projet tu parles,
vérifie dans sa base s'il existe (sinon il le crée, ou te pose la question en cas de doute), note qui tu attends
et jusqu'à quand, retient tes échéances, et te dit **quoi faire maintenant**.

Tout tourne sur ta machine : Spring Boot + SQLite + un modèle Ollama local. Aucune donnée ne sort.

> Contexte technique complet pour les développeurs et les agents : [`ARCHITECTURE.md`](ARCHITECTURE.md).

## Ce que tu peux lui dire

| Tu écris | Il fait |
|---|---|
| « Pas de dispo de CSI pour les qualifs de BIG cette semaine » | BIG passe en attente de CSI, revient à ton agenda lundi |
| « Nouveau projet : migration Postgres pour Desjardins, à livrer le 18 » | Crée le projet, échéance le 18, prochaine étape |
| « Pour la migration, j'ai fini l'inventaire, reste l'estimé » | Met à jour la prochaine étape (le projet n'est pas terminé) |
| « Le truc Desjardins, c'est pas pressé » | Reconnaît le projet par sa description, baisse la priorité |
| « big » alors que tu as *BIG data* et *BIG infra* | Te demande lequel ; ta réponse est retenue pour la prochaine fois |
| « Je fais quoi maintenant ? » / « C'est quoi mon horaire ? » | Répond sans rien modifier |
| « ABR attend Paul, et pour ats-client j'ai fini les tests » | Comprend les **deux projets** dans le même message et met chacun à jour séparément |
| « Plus d'échéance pour ABR », « je n'attends plus Paul », « ce n'est plus urgent » | Efface le champ visé (échéance, attente, priorité…) |
| « Renomme ABR en ABR-v2 », « ats-client s'appelle aussi ATS » | Renomme (l'ancien nom reste reconnu) ou ajoute / retire un surnom |
| « Supprime le projet KIT », « ABR fait maintenant partie d'ats-client » | Te demande de **confirmer** (boutons Confirmer / Annuler, ou « oui » / « annule ») avant de supprimer ou de fusionner |

Pendant qu'il travaille, tu vois sa progression (« Je cherche les projets… », « Analyse de ABR… »), sa **réflexion**
dans un bloc repliable si le modèle en produit (ex. `qwen3`), puis la réponse qui s'écrit en direct. Il comprend en 3 passes :
quels projets, quoi changer pour chacun, puis une réponse basée sur ce qui a vraiment été fait.

L'ordre de travail (« À faire maintenant », « Ensuite ») est calculé de façon déterministe et explicable
(échéance, priorité, retour d'attente, effort, temps sans y toucher) : bouton **Pourquoi ?**.

## Installer et lancer

1. Installe [Ollama](https://ollama.com) et un modèle adapté à ta machine :

   | Machine | Modèle conseillé |
   |---|---|
   | GPU 6–8 Go (ex. RTX 3050 portable), 16 Go de RAM | `ollama pull qwen2.5:7b` |
   | Mac Apple Silicon 32 Go et plus | `ollama pull qwen2.5:14b` |
   | Machine modeste, sans GPU | `ollama pull qwen2.5:3b` (moins fin) |

   L'application choisit automatiquement le meilleur modèle installé (liste `agenda.ollama.preferred`).
   Pour en imposer un : variable d'environnement `AGENDA_OLLAMA_MODEL`. Sans Ollama, elle fonctionne quand même
   en mode simplifié (en-têtes `PROJET - …` et noms de projets connus). Les modèles sans mode « réflexion »
   fonctionnent aussi : le bloc Réflexion est alors simplement absent.

2. Construis l'application **sur la plateforme cible** (jpackage embarque un runtime Java 25 ; pas besoin de Java
   pour l'utiliser) :

   ```powershell
   .\package.ps1              # Windows → dist\Agenda Copilot\Agenda Copilot.exe (+ zip)
   .\package.ps1 -Installer   # + installateur .exe (nécessite WiX)
   ```
   ```bash
   ./package.sh               # macOS → dist/Agenda Copilot.app + .dmg
   ```
   Le workflow GitHub Actions `package` construit les deux (Windows + macOS) sur un tag `v*` ou à la demande.

3. Lance l'app : elle démarre Ollama si besoin, ouvre une fenêtre dédiée et s'arrête quand tu fermes la fenêtre.
   Windows : Edge ou Chrome en mode application (sinon ton navigateur) ; relancer l'app rouvre la fenêtre.
   macOS : fenêtre native (WebKit) de l'app « Agenda Copilot » ; Cmd+Tab ou un clic sur l'icône du Dock la ramène au premier plan.

Données : `~/.agenda-copilot/agenda.db` (journal : `~/.agenda-copilot/app.log`).

## Mode test

Menu ⋯ → **Mode test (démo)** : base isolée (`~/.agenda-copilot/agenda-sandbox.db`) avec des projets `DEMO-*`.
Tes vraies données ne sont jamais touchées ; l'application redémarre toujours en production.

## Développement

```bash
./start.sh                    # API :8080 + interface Vite :5173 (rechargement à chaud)
cd backend && ./mvnw test     # tests (le LLM est simulé ; aucune donnée réelle touchée)
cd frontend && npm test       # analyseur du flux SSE
```
Prérequis : **JDK 25 obligatoire pour les tests** (avec un autre `java` par défaut, par exemple sur macOS :
`JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home mvn test`), Node 18+.

Le LLM est appelé via Spring AI (`spring-ai-ollama`). Réglages `agenda.ollama.*` (ou variables d'environnement) :
`base-url` (`OLLAMA_HOST`), `model` (`AGENDA_OLLAMA_MODEL`), `preferred`, `timeout` (120 s), `num-ctx` (8192), `keep-alive` (1 h).
L'assistant répond en streaming (SSE) sur `POST /api/assistant/messages/stream` ; les endpoints non streamés
(`POST /api/assistant/messages`, `/{id}/clarify`) restent disponibles. Détails : [`ARCHITECTURE.md`](ARCHITECTURE.md) §5.
