# `llmprovider` : plan d'implémentation (à cocher)

## Contexte
Version courte et actionnable de la conception `j-ai-pris-le-temps-reactive-hoare-…md` (la référence pour le
« pourquoi »). Ici : seulement **quoi coder, dans quel ordre, et quand c'est fini**.
Tout part de `backend/src/main/java/com/braindump/llmprovider/` (abrégé `llmprovider/`) ; les tests sont dans le même
chemin sous `src/test/`.

Lancer après chaque étape : `cd backend && ./mvnw spotless:apply && ./mvnw test`

---

## ✅ Étape 1 : squelette (fait)
`pom.xml` (Boot 4.2, Java 25, Modulith 2.2, Spring AI 2.1, Spotless), `BraindumpApplication`, `application.yml`
(`127.0.0.1`), `ModularStructureTest`.

---

## Étape 2 : finir l'API publique (`llmprovider/`)
Déjà fait : `LlmProvider`, `LlmProviderRequest`, `LlmProviderResponse`, `LlmProviderResponseListener`.

- [x] `LlmProviderResponseListener` : ajouter `@FunctionalInterface` + Javadoc (« rapide, ne lance pas d'exception, thread du fournisseur »)
- [x] `LlmProviderException` : `public abstract sealed class … extends RuntimeException permits LlmProviderUnavailableException, LlmProviderRejectedRequestException`, constructeur `(String message, Throwable cause)`
- [x] `LlmProviderUnavailableException` : `public final`, injoignable / délai dépassé
- [x] `LlmProviderRejectedRequestException` : `public final`, le fournisseur a refusé (modèle absent, etc.)
- [x] Exceptions rangées dans `llmprovider/exception/`, rendu public par `package-info.java` + `@NamedInterface`
- [x] **Test** `LlmProviderRequestTest`
  - `systemPrompt` `""` ou `"  "` → `null`
  - `expectedJsonSchema` `""` ou `"  "` → `null`
  - `userPrompt` `null`, `""` ou `"  "` → `IllegalArgumentException`
- [x] **Outil de test** `src/test/.../llmprovider/FakeLlmProvider implements LlmProvider`
  - constructeur `(List<String> preparedResponseChunks)`
  - `sendPrompt` : mémorise la requête dans `lastReceivedRequest`, envoie chaque morceau au listener, renvoie la concaténation (`modelName = "fake-model"`)

**Fini quand** : tests verts.

---

## Étape 3 : sélection du fournisseur (`llmprovider/selection/`)
- [ ] `SelectedLlmProvider` : `enum { OLLAMA, BOB_SHELL }`
- [ ] `LlmProviderSelectionProperties` : `@ConfigurationProperties("braindump.llm-provider") @Validated record (@NotNull SelectedLlmProvider selected)`
- [ ] Activer les properties : `@ConfigurationPropertiesScan` sur `BraindumpApplication`
- [ ] `pom.xml` : ajouter `spring-boot-starter-validation` (sinon `@NotNull` est ignoré)
- [ ] `application.yml` :
  ```yaml
  braindump:
    llm-provider:
      selected: ollama
  ```

**Fini quand** : l'appli démarre ; avec `selected: inconnu`, elle refuse de démarrer en nommant la propriété.

---

## Étape 4a : adaptateur Spring AI générique (`llmprovider/springai/`)
- [ ] `SpringAiChatOptionsBuilder` (interface)
  ```java
  ChatOptions buildChatOptions(LlmProviderRequest request);
  String modelName();
  ```
- [ ] `SpringAiExceptionTranslator` (classe) : `LlmProviderException translate(RuntimeException exception)`
  - connexion refusée, délai dépassé, HTTP 5xx, `TransientAiException` → `LlmProviderUnavailableException`
  - HTTP 4xx, `NonTransientAiException` → `LlmProviderRejectedRequestException`
  - (types exacts levés par le client Ollama 2.1 : à vérifier en écrivant la classe)
- [ ] `SpringAiLlmProvider implements LlmProvider`
  - constructeur `(ChatModel chatModel, SpringAiChatOptionsBuilder chatOptionsBuilder, SpringAiExceptionTranslator exceptionTranslator, String providerDisplayName)`
  - `sendPrompt`, dans l'ordre :
    1. messages : `SystemMessage` si présent, puis `UserMessage` (**pas** de `ChatClient`, pour ne pas interpréter les `{}`)
    2. `chatModel.stream(new Prompt(messages, chatOptionsBuilder.buildChatOptions(request)))`
    3. pour chaque `ChatResponse` : texte du contenu (pas le thinking) → listener **tout de suite** + `StringBuilder`
    4. `blockLast()`, mesurer la durée, renvoyer `LlmProviderResponse`
    5. `catch (RuntimeException e)` → `throw exceptionTranslator.translate(e)`
- [ ] **Test** `SpringAiLlmProviderTest` (faux `ChatModel` dont `stream` renvoie `Flux.just(3 réponses)`)
  - listener appelé 3 fois, dans l'ordre
  - texte final = concaténation
  - options du builder bien passées au `Prompt`
  - pas de `SystemMessage` quand `systemPrompt` est null
  - `ChatModel` qui lève une exception → exception traduite
- [ ] **Test** `SpringAiExceptionTranslatorTest` : un cas par ligne de la règle ci-dessus

**Fini quand** : tests verts, sans Ollama démarré.

---

## Étape 4b : Ollama (`llmprovider/springai/ollama/`)
- [ ] `OllamaThinkingMode` : `enum { ENABLED, DISABLED, MODEL_DEFAULT }` (même package)
- [ ] `OllamaLlmProviderProperties` : `@ConfigurationProperties("braindump.llm-provider.ollama") @Validated record`
  `(@NotBlank String modelName, Double temperature, Integer contextWindowTokens, String keepAlive, OllamaThinkingMode thinkingMode)`
- [ ] `OllamaChatOptionsBuilder implements SpringAiChatOptionsBuilder`
  - `OllamaChatOptions.builder()` : modèle, température, `numCtx`, `keepAlive`
  - thinking : rien si `MODEL_DEFAULT`, sinon activer / désactiver
  - schéma JSON posé **seulement** si `expectedJsonSchema != null` (nom exact de l'option en 2.1 : à vérifier)
- [ ] `OllamaLlmProviderConfiguration` : `@Configuration @ConditionalOnProperty(name = "braindump.llm-provider.selected", havingValue = "ollama")`
  - `@Bean LlmProvider` → `new SpringAiLlmProvider(ollamaChatModel, new OllamaChatOptionsBuilder(properties), new SpringAiExceptionTranslator(), "ollama / " + modelName)`
  - au démarrage : `log.warn` si `spring.ai.ollama.base-url` n'est pas `localhost` / `127.0.0.1`
- [ ] `application.yml` :
  ```yaml
  spring.ai.retry.max-attempts: 1
  spring.ai.ollama.base-url: http://127.0.0.1:11434
  braindump.llm-provider.ollama:
    model-name: qwen3:14b
    thinking-mode: model-default
  ```
- [ ] **Test** `OllamaChatOptionsBuilderTest`
  - schéma absent → pas de format ; schéma présent → format posé
  - les 3 `thinkingMode`
- [ ] **Test manuel** `OllamaLlmProviderManualTest` : `@SpringBootTest` + `@EnabledIfEnvironmentVariable(named = "OLLAMA_MANUAL_TEST", matches = "true")`, un vrai prompt court, réponse non vide

**Fini quand** : tests verts ; `OLLAMA_MANUAL_TEST=true ./mvnw test` passe avec Ollama démarré.

---

## Étape 5 : squelette Bob Shell (`llmprovider/bobshell/`) + test de sélection
- [ ] `BobShellLlmProviderProperties` : `@ConfigurationProperties("braindump.llm-provider.bob-shell") record (List<String> command, Duration timeout)`, sans valeurs par défaut
- [ ] `BobShellLlmProvider implements LlmProvider`
  - `sendPrompt` → `throw new UnsupportedOperationException("Le fournisseur Bob Shell n'est pas encore implémenté")`
  - `providerDisplayName()` → `"bob-shell (non implémenté)"`
- [ ] `BobShellLlmProviderConfiguration` : `@ConditionalOnProperty(… havingValue = "bob-shell")`, `@Bean LlmProvider`
- [ ] **Test** `BobShellLlmProviderTest` : `sendPrompt` lance `UnsupportedOperationException`
- [ ] **Test** `LlmProviderSelectionTest` (`ApplicationContextRunner`)
  - `ollama` → un seul `LlmProvider`, de type `SpringAiLlmProvider` (fournir un faux `OllamaChatModel` / `ChatModel`)
  - `bob-shell` → un seul `LlmProvider`, de type `BobShellLlmProvider`
  - absent ou `inconnu` → `context.getStartupFailure()` non null

**Fini quand** : tests verts, `ModularStructureTest` vert.

---

## Étape 6 : documentation
- [ ] Réécrire `ARCHITECTURE.md`, court : modules existants, port/adaptateurs, comment choisir le fournisseur, règles « 100 % local »
- [ ] Commit sur `feature/architecture-v2`

---

## Règles à garder en tête à chaque étape
- Les autres modules n'importent que `com.braindump.llmprovider` (jamais `.springai`, `.bobshell`, `.selection`).
- Pas de prompt ni de réponse dans les journaux INFO : fournisseur, modèle, taille, durée seulement.
- Aucune télémétrie vers l'extérieur.

## Vérification finale
```bash
cd backend && ./mvnw spotless:apply && ./mvnw test
OLLAMA_MANUAL_TEST=true ./mvnw test -Dtest=OllamaLlmProviderManualTest   # Ollama démarré
```
Démarrage avec `braindump.llm-provider.selected=inconnu` : refus clair qui nomme la propriété.
