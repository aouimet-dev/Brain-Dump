package com.agenda.assistant;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Comparaison tolérante de noms de projets : accents, casse, ponctuation, fautes de frappe, mots vides. */
final class Names {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Set<String> FILLERS = Set.of(
            "le", "la", "les", "l", "un", "une", "du", "de", "des", "d", "mon", "ma", "mes", "notre",
            "projet", "projets", "dossier", "sujet", "the", "project");

    private Names() {
    }

    /** « Le projet Big-Data ! » → « big data » */
    static String normalize(String text) {
        if (text == null) return "";
        var noAccents = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
        return NON_ALNUM.matcher(noAccents.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }

    /** Normalise et retire les mots vides en tête (« le projet big » → « big »). */
    static String key(String text) {
        var tokens = normalize(text).split(" ");
        int start = 0;
        while (start < tokens.length - 1 && FILLERS.contains(tokens[start])) start++;
        return String.join(" ", Arrays.copyOfRange(tokens, start, tokens.length)).strip();
    }

    /** Similarité dans [0, 1] entre une mention et un nom de projet. */
    static double similarity(String mention, String name) {
        var a = key(mention);
        var b = key(name);
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1;
        var ca = a.replace(" ", "");
        var cb = b.replace(" ", "");
        if (ca.equals(cb)) return 0.97;

        var ta = tokens(a);
        var tb = tokens(b);
        var shorter = ta.size() <= tb.size() ? ta : tb;
        var longer = shorter == ta ? tb : ta;
        if (longer.containsAll(shorter) && String.join("", shorter).length() >= 3) return 0.88;

        double edit = 1 - (double) levenshtein(ca, cb) / Math.max(ca.length(), cb.length());
        long common = ta.stream().filter(tb::contains).count();
        double jaccard = (double) common / (ta.size() + tb.size() - common);
        return Math.max(edit, jaccard);
    }

    /** Vrai si le nom apparaît tel quel (mots entiers) dans le texte. */
    static boolean appearsIn(String name, String text) {
        var n = normalize(name);
        return n.length() >= 2 && (" " + normalize(text) + " ").contains(" " + n + " ");
    }

    /** Titre lisible pour un nouveau projet à partir de ce que l'utilisateur a dit. */
    static String title(String mention) {
        var words = mention == null ? new String[0] : mention.strip().split("\\s+");
        int start = 0;
        while (start < words.length - 1 && FILLERS.contains(normalize(words[start]))) start++;
        var title = String.join(" ", Arrays.copyOfRange(words, start, Math.min(words.length, start + 8)))
                .replaceAll("[\\s.,;:!?]+$", "");
        if (title.isEmpty()) return "Nouveau projet";
        if (title.length() > 60) title = title.substring(0, 60).strip();
        return Character.toUpperCase(title.charAt(0)) + title.substring(1);
    }

    static int wordCount(String text) {
        var n = normalize(text);
        return n.isEmpty() ? 0 : n.split(" ").length;
    }

    private static Set<String> tokens(String normalized) {
        return Arrays.stream(normalized.split(" ")).collect(Collectors.toSet());
    }

    private static int levenshtein(String a, String b) {
        var prev = new int[b.length() + 1];
        var curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            var tmp = prev; prev = curr; curr = tmp;
        }
        return prev[b.length()];
    }
}
