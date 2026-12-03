<script setup>
import { ref, watch } from 'vue'

const props = defineProps({
  // Sujet à traiter maintenant (null = rien d'urgent)
  topic: { type: Object, default: null },
  // Phrase de conseil du moteur (null si le sujet n'est pas celui recommandé)
  advice: { type: String, default: null },
  reasoning: { type: String, default: null }
})

const emit = defineEmits(['complete', 'snooze', 'open'])

const showWhy = ref(false)
watch(() => props.topic?.id, () => { showWhy.value = false })

const effortLabel = { QUICK_WIN: 'Rapide · ~15 min', DEEP_WORK: 'Travail de fond' }
</script>

<template>
  <section aria-labelledby="focus-label">
    <p id="focus-label" class="text-[13px] font-semibold uppercase tracking-wide text-accent">
      À faire maintenant
    </p>

    <!-- Rien d'urgent -->
    <div v-if="!topic" class="mt-3 rounded-md border border-line bg-surface px-6 py-8">
      <p class="text-xl font-semibold text-ink">Rien d'urgent.</p>
      <p class="mt-1 text-muted">Vide ta tête dans la zone ci-dessous : je m'occupe de trier.</p>
    </div>

    <!-- Action principale -->
    <div v-else class="mt-3 rounded-md border border-ink/30 bg-surface px-6 py-6 sm:px-8 sm:py-7">
      <h2
        class="text-[28px] leading-tight font-semibold text-ink cursor-pointer break-words hover:underline underline-offset-4"
        @click="emit('open', topic.id)"
      >
        {{ topic.title }}
      </h2>

      <p v-if="advice || topic.currentSummary" class="mt-3 text-[17px] leading-relaxed text-ink">
        {{ advice || topic.currentSummary }}
      </p>

      <p v-if="effortLabel[topic.estimatedEffort]" class="mt-2 text-sm text-faint">
        {{ effortLabel[topic.estimatedEffort] }}
      </p>

      <div class="mt-6 flex flex-wrap items-center gap-3">
        <button
          @click="emit('complete', topic.id)"
          class="rounded-md bg-accent px-5 py-2.5 font-semibold text-accent-ink transition hover:opacity-90"
        >
          C'est fait
        </button>
        <button
          @click="emit('snooze', topic.id)"
          class="rounded-md border border-line px-4 py-2.5 font-medium text-muted transition hover:text-ink hover:border-faint"
        >
          Reporter à demain
        </button>
        <button
          v-if="reasoning"
          @click="showWhy = !showWhy"
          class="ml-auto text-sm text-faint underline underline-offset-4 hover:text-ink"
          :aria-expanded="showWhy"
        >
          {{ showWhy ? 'Masquer' : 'Pourquoi ?' }}
        </button>
      </div>

      <p v-if="showWhy && reasoning" class="mt-4 border-t border-line pt-4 text-sm leading-relaxed text-muted">
        {{ reasoning }}
      </p>
    </div>
  </section>
</template>
