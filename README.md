# Brain Dump

**Vide ta tête, il te dit quoi faire.** Tu écris en vrac tout ce que tu sais, autant de fois que tu veux, sans attendre.
Un modèle local trie en tâches classées par catégorie, note qui tu attends et tes échéances ; en arrière-plan, un modèle
de réflexion relit tout et te propose **ta prochaine tâche**, avec le pourquoi.

Tout tourne sur ta machine : Spring Boot + SQLite + Ollama. Aucune donnée ne sort.

> Contexte technique pour les développeurs et les agents : [`ARCHITECTURE.md`](ARCHITECTURE.md).

## Comment ça marche

| Tu écris | Il fait |
|---|---|
| « Renouveler le passeport avant le 20, et appeler le garage pour les pneus » | 2 tâches : *Admin* avec échéance, *Auto* marquée rapide (quick win) |
| « J'attends les chiffres de Paul pour l'estimé Desjardins » | La tâche passe en attente de Paul (retour demain si tu ne dis pas quand) |
| « Paul m'a envoyé les chiffres. Le garage, c'est réglé. » | L'estimé redevient à faire, le garage est terminé |
| Trois dumps d'affilée | Triés en lot, puis **une** réflexion 20 s après le dernier |

- **Triage** (modèle rapide) : dès qu'un dump arrive. Le fil à droite montre ce qui a été fait pour chaque dump.
- **Réflexion** (modèle plus fort, en arrière-plan) : choisit la prochaine tâche, explique pourquoi, signale ce qui
  bloque (« 3 tâches attendent Paul »), et condense ce que tu as dit de chaque tâche.
- **Commandes** dans la zone de texte : `/next` (réfléchir maintenant), `/test` (mode test), `/reset`, `/aide`.
- **Barre d'état** en haut : modèles utilisés, travail en cours, dumps en attente si Ollama ne répond pas, modèle conseillé
  à installer. Un clic pour choisir le modèle de chaque rôle.
- **Mode test** (`/test`) : copie ta vraie base ; tu testes modèles et dumps sur tes vraies tâches sans jamais y toucher.

## Installer et lancer

1. Installe [Ollama](https://ollama.com) et des modèles :

   | Machine | Triage | Réflexion |
   |---|---|---|
   | Mac Apple Silicon 32 Go+ | `ollama pull qwen2.5:7b` | `ollama pull qwen3:14b` (ou `gpt-oss:20b`, voir [banc d'essai](docs/banc-essai.md)) |
   | GPU 6–8 Go, 16 Go de RAM | `qwen2.5:7b` | `qwen3:8b` |
   | Machine modeste | `qwen3:4b` ou `llama3.2:3b` | le même |

   L'app prend le premier modèle installé de chaque liste (`braindump.models.*` dans `application.yml`) ; tu peux en
   imposer un depuis la barre d'état (mémorisé).

2. Construis l'app **sur la plateforme cible** (runtime Java 25 embarqué) :
   ```bash
   ./package.sh               # macOS → dist/Brain Dump.app + .dmg
   ```
   ```powershell
   .\package.ps1              # Windows → dist\Brain Dump\Brain Dump.exe (+ zip ; -Installer pour un .exe d'installation)
   ```
   Le workflow GitHub `package` construit les deux sur un tag `v*` (ou à la demande depuis l'onglet Actions).

3. Lance l'app : elle démarre Ollama si besoin et ouvre sa fenêtre (macOS : fenêtre native, Dock et Cmd+Tab).

Données : macOS `~/Library/Application Support/Brain Dump/`, Windows `%LOCALAPPDATA%\Brain Dump\` (journal dans `logs/`).
Au premier lancement, les projets ouverts de l'ancienne app (Agenda Copilot, `~/.agenda-copilot/`) sont importés ;
l'ancien dossier n'est pas modifié.

## Développement

```bash
./start.sh                    # API :8080 + interface Vite :5173
cd backend && ./mvnw test     # JDK 25 obligatoire ; le modèle est simulé, aucune donnée réelle touchée
cd frontend && npm test
```
Sur macOS, si le `java` par défaut n'est pas un JDK 25 :
`JAVA_HOME=$(/usr/libexec/java_home -v 25) ./mvnw test`.
