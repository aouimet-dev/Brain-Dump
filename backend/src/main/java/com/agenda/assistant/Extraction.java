package com.agenda.assistant;

import java.util.List;

/**
 * Sortie de la passe 1 : liste des mentions de projets et indicateur de question.
 *
 * <p>Chaque mention porte :
 * <ul>
 *   <li>{@code mention} – le nom ou surnom utilisé dans le message ;</li>
 *   <li>{@code excerpt} – uniquement la partie du message qui concerne ce projet ;</li>
 *   <li>{@code suggestedTopicId} – l'id du projet dans PROJETS si le modèle l'identifie, ou null ;</li>
 *   <li>{@code relation} – optionnel : « MERGE_INTO:<nom> » si le message implique une fusion (ex. « ABR fait
 *       maintenant partie de ats-client »). Ignoré si null ou vide.</li>
 * </ul>
 *
 * <p>Si {@code question} est {@code true}, le message est une interrogation (« je fais quoi ? ») et
 * {@code mentions} est vide : aucune modification ne doit être effectuée.
 */
record Extraction(boolean question, List<Mention> mentions) {

    Extraction {
        mentions = mentions == null ? List.of() : mentions.stream().filter(m -> m != null).toList();
    }

    record Mention(
            String mention,
            String excerpt,
            Long suggestedTopicId,
            String relation) {

        /** Extrait non-nul et non-vide, ou {@code fallback}. */
        String effectiveExcerpt(String fallback) {
            return excerpt == null || excerpt.isBlank() ? fallback : excerpt.strip();
        }
    }

    static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "question": {"type": "boolean"},
                "mentions": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "mention":          {"type": "string"},
                      "excerpt":          {"type": "string"},
                      "suggestedTopicId": {"type": ["integer", "null"]},
                      "relation":         {"type": ["string", "null"]}
                    },
                    "required": ["mention", "excerpt", "suggestedTopicId", "relation"]
                  }
                }
              },
              "required": ["question", "mentions"]
            }
            """;
}
