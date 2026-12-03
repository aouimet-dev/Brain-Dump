# Agenda Copilot 🧠⚡

**Chief of Staff & Moteur de Décision Local pour Développeur**

Agenda Copilot transforme la gestion de vos projets et de vos priorités : au lieu de maintenir manuellement un tableau lourd et d'ouvrir chaque fil de discussion pour savoir où vous en êtes, vous saisissez simplement vos notes en langage naturel (*ex: "Pas de dispo de CSI pour les qualifs de BIG cette semaine"*). 

Le moteur d'arbitrage réévalue l'ensemble de votre agenda avec **Ollama** en local, met à jour les synthèses vivantes, planifie les réveils et affiche en temps réel la **« Prochaine Meilleure Action » (Next Best Action)**.

> 📘 **Contexte complet pour développeurs / agents : voir [`ARCHITECTURE.md`](ARCHITECTURE.md)** (stack, structure, flux de données, règles d'isolation du LLM, build & tests).

---

## 🧪 Mode Test (Sandbox)

L'option **Mode test (démo)** du menu ⋯ de l'en-tête bascule l'application sur une base de démonstration isolée (`~/.agenda-copilot/agenda-sandbox.db`) pré-remplie de sujets `DEMO-*`. Vos vraies données (`~/.agenda-copilot/agenda.db`) ne sont jamais touchées.
- Un bandeau « Mode test » signale le mode actif ; **Réinitialiser la démo** restaure les données de démo.
- Le mode est en mémoire : l'application redémarre toujours en **Production**.
- API : `GET/PUT /api/settings/mode`, `POST /api/settings/sandbox/reset`, `POST /api/settings/sandbox/seed` (reset/seed refusés hors sandbox, HTTP 409).

---

## 🏗️ Architecture Technique

```
┌─────────────────────────────────────────────────────────────┐
│                    Vue.js 3 + Tailwind CSS                  │
│   (« À faire maintenant », Brain Dump, Ensuite, En attente)│
└──────────────────────────────┬──────────────────────────────┘
                               │ REST API (JSON)
┌──────────────────────────────▼──────────────────────────────┐
│                  Spring Boot 3.3.5 (Java 21)                │
│  ┌───────────────────────┐      ┌─────────────────────────┐ │
│  │ DecisionEngineService │◄────►│ Ollama (qwen2.5/llama)  │ │
│  └───────────┬───────────┘      └─────────────────────────┘ │
│              │ JPA / Dialect Hibernate                      │
│  ┌───────────▼───────────┐                                  │
│  │ SQLite DB (agenda.db) │ (Modèle Hybride Relationnel/JSON)│
│  └───────────────────────┘                                  │
└─────────────────────────────────────────────────────────────┘
```

### 1. Backend (`/backend`)
- **Java 21** & **Spring Boot 3.3.5**
- **SQLite 3** (`agenda.db` + `agenda-sandbox.db`, routage par mode via `RoutingDataSource`) via `org.xerial:sqlite-jdbc` et `hibernate-community-dialects`
- **Ollama Client REST** (`/api/generate` avec structured output JSON)
- Entités clés :
  - [`TopicItem`](backend/src/main/java/com/agenda/model/TopicItem.java:1) : Sujet avec synthèse vivante, état (`ACTIONABLE`, `WAITING_ON_OTHER`, `SNOOZED`, `DONE`), estimation d'effort (`QUICK_WIN`, `DEEP_WORK`) et `contextData` (JSON libre).
  - [`SignalLog`](backend/src/main/java/com/agenda/model/SignalLog.java:1) : Historique chronologique immuable des notes saisies.
  - [`AdvisoryState`](backend/src/main/java/com/agenda/model/AdvisoryState.java:1) : Conseil d'arbitrage global actif, justification et recommandation.

### 2. Frontend (`/frontend`)
- **Vue.js 3** (Composition API, `<script setup>`) + **Vite**
- **Tailwind CSS** + **Lucide Icons**
- Composants :
  - [`AdvisoryHero.vue`](frontend/src/components/AdvisoryHero.vue:1) : Carte « À faire maintenant » : l'unique action à traiter, avec « C'est fait » / « Reporter ».
  - [`BrainDumpInput.vue`](frontend/src/components/BrainDumpInput.vue:1) : Zone de texte multi-lignes pour vider sa tête (Entrée envoie, Maj+Entrée = nouvelle ligne).
  - [`ActionableList.vue`](frontend/src/components/ActionableList.vue:1) : Liste compacte « Ensuite » : case à cocher pour terminer, durée estimée, « Reporter » au survol.
  - [`WaitingList.vue`](frontend/src/components/WaitingList.vue:1) : Section repliée par défaut : sujets en attente, qui on attend et date de réveil.

---

## 🍏 Application macOS Native (`Agenda Copilot.app`)

Une application macOS autonome avec icône haute résolution est prête.

### Ajouter à votre Dock macOS :
1. Ouvrez le dossier dans Finder ou allez dans `~/Applications`.
2. Glissez-déposez **`Agenda Copilot.app`** directement dans votre **Dock** (barre d'applications en bas).
3. Cliquez sur l'icône dans le Dock pour lancer l'application en mode fenêtre dédiée (App Window) !

### Recompiler l'application macOS :
```bash
./build-macos-app.sh
```

---

## 🚀 Démarrage en Mode Développement

### Prérequis
1. **Java 21** & **Maven 3.8+**
2. **Node.js 18+** & **npm**
3. **Ollama** lancé en local :
   ```bash
   ollama run qwen2.5:32b
   # ou
   ollama run llama3.2
   ```

### Lancement dev (Hot reload Vue + Backend)

```bash
./start.sh
```

- **Dashboard UI** : [http://localhost:5173](http://localhost:5173)
- **Backend API** : [http://localhost:8080](http://localhost:8080)
- **Base SQLite** : `~/.agenda-copilot/agenda.db` (Production) / `~/.agenda-copilot/agenda-sandbox.db` (Mode Test)

---

## 🧪 Tests

```bash
# Backend unit & integration tests (bases dédiées target/test-*.db, Ollama mocké)
cd backend && mvn test

# Frontend build
cd frontend && npm run build
```
