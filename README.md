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
   en mode simplifié (en-têtes `PROJET - …` et noms de projets connus).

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
```
Prérequis : JDK 25, Node 18+.
