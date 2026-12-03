<script setup>
import { ref, watch, computed } from 'vue'
import { dayLabel, effortLabel } from '../api.js'

const props = defineProps({
  // { topic, score, reasons } ou null
  next: { type: Object, default: null }
})
const emit = defineEmits(['complete', 'snooze', 'open'])

const showWhy = ref(false)
watch(() => props.next?.topic.id, () => { showWhy.value = false })

const topic = computed(() => props.next?.topic)
const meta = computed(() => [
  topic.value?.dueOn ? `Échéance : ${dayLabel(topic.value.dueOn)}` : '',
  effortLabel[topic.value?.effort] || ''
].filter(Boolean).join(' · '))
</script>

<template>
  <section aria-labelledby="focus-label">
    <p id="focus-label" class="text-[13px] font-semibold uppercase tracking-wide text-accent">À faire maintenant</p>

    <div v-if="!topic" class="mt-3 rounded-md border border-line bg-surface px-6 py-8">
      <p class="text-xl font-semibold text-ink">Rien d'urgent.</p>
      <p class="mt-1 text-muted">Parle-moi de ce qui t'occupe : je trie, je planifie et je te dis quoi faire.</p>
    </div>

    <div v-else class="mt-3 rounded-md border border-ink/30 bg-surface px-6 py-6">
      <button class="text-left text-sm font-semibold uppercase tracking-wide text-muted hover:text-ink" @click="emit('open', topic.id)">
        {{ topic.title }}
      </button>
      <h2 class="mt-1 break-words text-[26px] font-semibold leading-tight text-ink">
        {{ topic.nextStep || topic.title }}
      </h2>
      <p v-if="topic.summary" class="mt-3 text-[16px] leading-relaxed text-muted">{{ topic.summary }}</p>
      <p v-if="meta" class="mt-2 text-sm text-faint">{{ meta }}</p>

      <div class="mt-6 flex flex-wrap items-center gap-3">
        <button class="rounded-md bg-accent px-5 py-2.5 font-semibold text-accent-ink transition hover:opacity-90" @click="emit('complete', topic.id)">
          C'est fait
        </button>
        <button class="rounded-md border border-line px-4 py-2.5 font-medium text-muted transition hover:border-faint hover:text-ink" @click="emit('snooze', topic.id)">
          Reporter à demain
        </button>
        <button
          v-if="next.reasons.length"
          class="ml-auto text-sm text-faint underline underline-offset-4 hover:text-ink"
          :aria-expanded="showWhy"
          @click="showWhy = !showWhy"
        >
          {{ showWhy ? 'Masquer' : 'Pourquoi ?' }}
        </button>
      </div>
      <p v-if="showWhy" class="mt-4 border-t border-line pt-4 text-sm text-muted">{{ next.reasons.join(' · ') }}</p>
    </div>
  </section>
</template>
