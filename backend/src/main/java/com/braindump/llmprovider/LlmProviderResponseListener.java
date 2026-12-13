package com.braindump.llmprovider;

/**
 * Receives the text of an LLM response piece by piece, while the response is being generated.
 *
 * <p>{@link LlmProvider#sendPrompt} always returns the complete response text at the end. This listener exists for
 * callers that also want to show progress live, for example by relaying each chunk to the browser. Callers that only
 * need the final text pass {@link #IGNORE_RESPONSE_CHUNKS}.
 *
 * <p>Contract for implementations:
 *
 * <ul>
 *   <li><b>Called on the provider's thread</b>, synchronously, during generation: {@code sendPrompt} does not return
 *       before every chunk has been handed to the listener.
 *   <li><b>Must return quickly.</b> The provider waits for the listener before reading the next chunk, so slow work
 *       here (blocking I/O, heavy processing) slows down the whole generation.
 *   <li><b>Must not throw.</b> An exception thrown here interrupts the generation and propagates out of
 *       {@code sendPrompt}. Handle display errors inside the listener (for example a closed browser connection).
 *   <li>Chunks arrive in order, exactly once each. Concatenating every chunk gives the text returned in
 *       {@link LlmProviderResponse#responseText()}.
 * </ul>
 */
@FunctionalInterface
public interface LlmProviderResponseListener {

    /**
     * Handles the next chunk of response text, as soon as the provider receives it.
     *
     * @param responseTextChunk the next piece of the response content, never {@code null} and never empty: providers
     *     skip empty chunks. It holds only the answer text, never the model's thinking. It is not split on line or word
     *     boundaries.
     */
    void onResponseTextChunk(String responseTextChunk);

    /**
     * A listener that discards every chunk.
     *
     * <p>Use it when only the final text returned by {@link LlmProvider#sendPrompt} matters, for example a response
     * that is parsed as JSON once complete.
     */
    LlmProviderResponseListener IGNORE_RESPONSE_CHUNKS = responseTextChunk -> {};
}
