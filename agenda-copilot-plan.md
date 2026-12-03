# Plan : Agenda Intelligent & Moteur d'Aiguillage (Spring Boot + Vue.js + Spring AI)

## Vue d'ensemble
Développement d'un assistant de gestion des priorités et de l'agenda personnel qui élimine la charge mentale de réflexion. 
L'application repose sur un **modèle hybride et organique** dans SQLite (champs opérationnels indexés + contexte JSON libre sans schéma rigide). À chaque nouveau message ou note en langage naturel, le moteur d'intelligence artificielle (Spring AI / Ollama) réévalue l'ensemble des sujets actifs pour maintenir une synthèse vivante de chaque dossier et proposer la **« Prochaine Meilleure Action » (Next Best Action)** immédiate.

---

## Modèle de Données Hybride (SQLite)

- **`TopicItem`** :
  - `id` (Long, auto-incrémenté)
  - `title` (String - Titre ou désignation du sujet)
  - `current_summary` (String - Synthèse vivante de 1 à 2 phrases maintenue par l'IA)
  - `state` (Enum/String : `ACTIONABLE`, `WAITING_ON_OTHER`, `SNOOZED`, `DONE`)
  - `waiting_on` (String - Personne, groupe ou service attendu, nullable)
  - `wake_up_at` (LocalDateTime - Date de rappel ou de fin de mise en pause, nullable)
  - `estimated_effort` (Enum/String : `QUICK_WIN`, `DEEP_WORK`, `UNKNOWN`)
  - `context_data` (Text/JSON - Métadonnées libres gérées par l'IA : tags, dépendances, liens, détails spécifiques)
  - `updated_at` (LocalDateTime)

- **`SignalLog`** :
  - `id` (Long, auto-incrémenté)
  - `topic_id` (Long, nullable)
  - `raw_content` (String - Texte brut de la mise à jour saisie)
  - `created_at` (LocalDateTime)

- **`AdvisoryState`** :
  - `id` (Long)
  - `recommendation_text` (String - Conseil textuel formulé par l'IA)
  - `suggested_topic_id` (Long - ID du sujet prioritaire recommandé, nullable)
  - `reasoning` (String - Justification du choix de priorisation)
  - `computed_at` (LocalDateTime)

---

## Sous-tâches

### Sub-Task 1: Initialisation du socle Spring Boot 3 & Persistance SQLite
- **Intent**: Mettre en place l'infrastructure backend en Java 21 avec Spring Boot 3, la configuration SQLite locale (`agenda.db`) et le schéma hybride relationnel/JSON.
- **Expected Outcomes**: Backend Spring Boot fonctionnel avec connexion automatique à SQLite, création du schéma et tests de persistance validés.
- **Todo List**:
  - [ ] Créer la structure du projet backend Maven avec Spring Boot 3.x, Spring Data JPA, pilote SQLite JDBC, Spring AI (Ollama Starter), Lombok et validation.
  - [ ] Configurer `application.yml` pour cibler la base SQLite locale `./agenda.db` avec dialecte Hibernate approprié.
  - [ ] Créer les entités JPA `TopicItem`, `SignalLog`, et `AdvisoryState`.
  - [ ] Créer les repositories Spring Data JPA associés avec méthodes de recherche optimisées (sujets actifs, sujets à réveiller).
- **Relevant Context**: `backend/pom.xml`, `backend/src/main/resources/application.yml`, `backend/src/main/java/com/agenda/`
- **Status**: `[ ] pending`

---

### Sub-Task 2: Moteur d'Arbitrage et d'Analyse Contextuelle (Spring AI)
- **Intent**: Concevoir et implémenter le service d'IA qui analyse les notes en langage naturel, met à jour la synthèse vivante de chaque sujet et réévalue l'ensemble de l'agenda pour formuler le conseil immédiat.
- **Expected Outcomes**: Service Spring AI autonome produisant des DTOs structurés pour la mise à jour des sujets et la recommandation d'action immédiate.
- **Todo List**:
  - [ ] Configurer le client Spring AI (`ChatClient`) branché sur Ollama (Llama 3.2, Qwen 2.5 ou modèle configurable).
  - [ ] Définir les DTOs structurés pour la sortie du LLM (identification du sujet, statut, synthèse mise à jour, réveil/attente, recommandation globale).
  - [ ] Rédiger les prompts d'aiguillage injectant l'état courant de tous les sujets actifs pour un arbitrage global cohérent.
  - [ ] Implémenter le service `DecisionEngineService` assurant la transition d'état et la sauvegarde de la recommandation active.
- **Relevant Context**: `backend/src/main/java/com/agenda/service/DecisionEngineService.java`
- **Status**: `[ ] pending`

---

### Sub-Task 3: API REST & Endpoints de Contrôle
- **Intent**: Développer l'API REST pour permettre au frontend d'enregistrer des messages bruts, de récupérer l'agenda consolidé et d'effectuer des actions rapides en un clic.
- **Expected Outcomes**: Endpoints testés et documentés pour l'ensemble des interactions utilisateur.
- **Todo List**:
  - [ ] Créer `POST /api/signals` : Réception d'une note en langage naturel -> exécution du moteur de décision -> retour du nouvel état et du conseil mis à jour.
  - [ ] Créer `GET /api/agenda` : Synthèse complète (conseil actif, sujets actionnables, sujets en attente/sommeil, historique).
  - [ ] Créer `PATCH /api/topics/{id}/done` : Clôture d'un sujet -> recalcul léger de la recommandation.
  - [ ] Créer `PATCH /api/topics/{id}/snooze` : Mise en pause manuelle ou modification de la date de réveil.
- **Relevant Context**: `backend/src/main/java/com/agenda/controller/AgendaController.java`
- **Status**: `[ ] pending`

---

### Sub-Task 4: Frontend Vue.js 3 - Interface "Focus & Décision"
- **Intent**: Concevoir une interface utilisateur réactive (Vite + Vue 3 + Tailwind CSS + Lucide Icons) pensée pour éliminer la friction cognitive.
- **Expected Outcomes**: Dashboard fluide avec bannière proactive "🎯 Que faire maintenant", zone de saisie rapide (Brain Dump) et vue claire des sujets par état d'action.
- **Todo List**:
  - [ ] Initialiser le projet frontend avec Vite, Vue 3, Tailwind CSS et Pinia.
  - [ ] Développer le composant **Bannière de Conseil Proactif** : Affiche la recommandation IA avec justification et boutons d'action rapide ("Fait", "Reporter").
  - [ ] Développer le composant **Zone Brain Dump** : Champ de saisie instantané avec raccourci clavier (`Cmd+K` ou `Entrée`) et indicateur d'analyse.
  - [ ] Développer les vues d'organisation :
    - Section *« En ce moment »* (Sujets actionnables avec badge Quick-win vs Tâche de fond).
    - Section *« En attente & En pause »* (Sujets bloqués avec mention du tiers et date de réveil).
  - [ ] Relier le frontend à l'API REST backend.
- **Relevant Context**: `frontend/src/`
- **Status**: `[ ] pending`

---

### Sub-Task 5: Intégration et Validation des Scénarios Clés
- **Intent**: Valider la réactivité du système et la pertinence des arbitrages sur des scénarios réels.
- **Expected Outcomes**: Validation de bout en bout des scénarios de blocage externe, de quick-win et de redémarrage sans perte de données.
- **Todo List**:
  - [ ] Tester le scénario de blocage tiers : *"Pas de dispo cette semaine pour CSI sur BIG"* -> Vérifier que BIG passe en pause jusqu'à lundi prochain et que le conseil bascule sur une alternative actionnable.
  - [ ] Tester le scénario quick-win : *"J'ai 15 minutes, que puis-je débloquer ?"* -> Vérifier l'adéquation de la réponse.
  - [ ] Valider la robustesse de la base `agenda.db` après arrêt et redémarrage de l'application.
- **Relevant Context**: Tests end-to-end backend et frontend.
- **Status**: `[ ] pending`
