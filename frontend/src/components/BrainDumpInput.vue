<script setup>
import { ref, computed } from 'vue'

const props = defineProps({
  loading: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['submit-signal'])

const content = ref('')
const hasContent = computed(() => content.value.trim().length > 0)

const handleSubmit = () => {
  if (!hasContent.value || props.loading) return
  emit('submit-signal', content.value.trim())
  content.value = ''
}

// Entrée envoie, Maj+Entrée = nouvelle ligne (ignoré pendant une composition IME)
const onKeydown = (e) => {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    handleSubmit()
  }
}
</script>

<template>
  <form @submit.prevent="handleSubmit" aria-label="Vider sa tête">
    <label for="brain-dump" class="text-[13px] font-semibold uppercase tracking-wide text-faint">
      Ce que tu sais, ce que tu penses
    </label>

    <div class="mt-3 rounded-md border border-line bg-surface focus-within:border-faint">
      <textarea
        id="brain-dump"
        v-model="content"
        :disabled="loading"
        rows="3"
        placeholder="Ex : Pas de dispo de CSI pour les qualifs de BIG cette semaine. Je dois aussi relancer Marie sur le budget."
        class="block w-full resize-none bg-transparent px-4 pt-3 text-[16px] leading-relaxed text-ink placeholder:text-faint focus:outline-none disabled:opacity-60"
        @keydown="onKeydown"
      ></textarea>

      <div class="flex items-center justify-between gap-3 px-4 pb-3 pt-1">
        <span class="text-sm text-faint">
          <template v-if="loading">Analyse en cours…</template>
          <template v-else>Entrée pour envoyer · Maj+Entrée pour une nouvelle ligne</template>
        </span>
        <button
          type="submit"
          :disabled="!hasContent || loading"
          class="rounded-md border px-4 py-1.5 text-sm font-semibold transition disabled:cursor-not-allowed"
          :class="hasContent && !loading
            ? 'border-accent bg-accent text-accent-ink hover:opacity-90'
            : 'border-line text-faint'"
        >
          Envoyer
        </button>
      </div>
    </div>
  </form>
</template>
