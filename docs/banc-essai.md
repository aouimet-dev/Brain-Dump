# Banc d'essai des modèles

But : choisir le modèle de **réflexion** (et vérifier celui de triage) sur des dumps réalistes, sans toucher ta vraie base.

## Préparer

1. Installe les candidats : `ollama pull qwen3:14b`, `ollama pull gpt-oss:20b` (≈ 16 Go de RAM), garde `qwen2.5:7b` pour le triage.
2. Lance l'app, tape `/test` : tu travailles sur une copie de ta base.
3. Barre d'état → choisis le modèle de réflexion à tester. Tape `/reset` avant chaque modèle pour repartir de la même copie.

## Les 5 dumps (à envoyer à la suite, sans attendre)

1. « Faut que je renouvelle mon passeport avant le 20. Appeler le garage pour les pneus d'hiver, 5 minutes. »
2. « Pour Desjardins, j'attends les chiffres de Paul avant de finir l'estimé, à livrer vendredi prochain. Préparer la présentation du sprint review pour lundi, gros morceau. »
3. « Marie m'a demandé une revue du contrat de bail, pas pressé. Je dois aussi payer la facture d'Hydro. »
4. « Paul m'a enfin envoyé les chiffres pour Desjardins. Le garage, c'est réglé. »
5. « Je suis crevé, je n'ai qu'une heure devant moi avant une réunion. »

Puis `/next`.

## Noter, pour chaque modèle

| Critère | qwen3:14b | gpt-oss:20b | qwen3:8b |
|---|---|---|---|
| Triage : tâches et catégories correctes (aucune info collée à la mauvaise tâche) | | | |
| Après le dump 4 : l'estimé Desjardins redevient à faire, le garage est terminé | | | |
| Prochaine tâche après le dump 5 : crédible pour 1 h et peu d'énergie ? | | | |
| `why` : clair, juste, sans invention | | | |
| Observations : vérifiables, citent de vrais #id | | | |
| Résumés : le fond, sans recopier la ligne de la tâche | | | |
| Temps de la réflexion (`logs/app.log`) | | | |
| JSON toujours lisible (aucun dump « Non compris ») | | | |

Le gagnant passe en tête de `braindump.models.reflection` dans `backend/src/main/resources/application.yml`.

## Référence : `qwen2.5:7b` pour les deux rôles (Windows, 4 déc. 2026)

Triage correct après les corrections du prompt et du garde-fou `related()` ; catégorie parfois discutable (« Admin »
pour l'estimé), dates relatives approximatives (« vendredi prochain »), observations souvent fausses : un modèle de
réflexion plus gros est conseillé. Temps : triage 15–45 s, réflexion ≈ 40 s.
