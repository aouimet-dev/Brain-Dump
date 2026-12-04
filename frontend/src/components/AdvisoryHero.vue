<script setup>
import { ref, watch, computed } from 'vue'
import { ChevronRight, Lightbulb } from 'lucide-vue-next'
import { dayLabel, time } from '../api.js'

const props = defineProps({
  // { task, why, analysis, model, at } ou null
  next: { type: Object, default: null },
  insights: { type: Array, default: () => [] },
  reflecting: { type: Boolean, default: false }
})
const emit = defineEmits(['complete', 'snooze', 'open', 'reflect'])

const showAnalysis = ref(false)
watch(() => props.next?.task.id, () => { showAnalysis.value = false })

const task = computed(() => props.next?.task)
const meta = computed(() => [
  task.value?.category,
  task.value?.dueOn ? `Échéance : ${dayLabel(task.value.dueOn)}` : '',
  task.value?.quick ? 'Rapide' : ''
].filter(Boolean).join(' · '))
</script>

<template>
  <section aria-labelledby="focus-label">
    <div class="flex items-center justify-between">
      <p id="focus-label" class="text-[13px] font-semibold uppercase tracking-wide text-accent">À faire maintenant</p>
      <span v-if="reflecting" class="flex items-center gap-1.5 text-[13px] text-muted">
        <span class="inline-block h-1.5 w-1.5 animate-pulse rounded-full bg-accent"></span> Réflexion en cours…
      </span>
      <button v-else class="text-[13px] text-faint underline underline-offset-4 hover:text-ink" @click="emit('reflect')">Et maintenant ?</button>
    </div>

    <div v-if="!task" class="mt-3 rounded-md border border-line bg-surface px-6 py-8">
      <p class="text-xl font-semibold text-ink">{{ reflecting ? 'Je réfléchis à ta prochaine tâche…' : 'Rien de proposé pour l\'instant.' }}</p>
      <p class="mt-1 text-muted">Vide ta tête à droite : je trie, puis je te dis quoi faire.</p>
    </div>

    <div v-else class="mt-3 rounded-md border border-ink/30 bg-surface px-6 py-6">
      <button class="text-left" @click="emit('open', task.id)">
        <h2 class="break-words text-[26px] font-semibold leading-tight text-ink hover:underline underline-offset-4">{{ task.title }}</h2>
      </button>
      <p v-if="meta" class="mt-1 text-sm text-faint">{{ meta }}</p>
      <p v-if="next.why" class="mt-3 text-[16px] leading-relaxed text-ink">{{ next.why }}</p>
      <p v-if="task.summary" class="mt-2 text-[15px] leading-relaxed text-muted">{{ task.summary }}</p>

      <div class="mt-6 flex flex-wrap items-center gap-3">
        <button class="rounded-md bg-accent px-5 py-2.5 font-semibold text-accent-ink transition hover:opacity-90" @click="emit('complete', task.id)">
          C'est fait
        </button>
        <button class="rounded-md border border-line px-4 py-2.5 font-medium text-muted transition hover:border-faint hover:text-ink" @click="emit('snooze', task.id)">
          Reporter à demain
        </button>
        <button
          v-if="next.analysis"
          class="ml-auto flex items-center gap-1 text-sm text-faint hover:text-ink"
          :aria-expanded="showAnalysis"
          @click="showAnalysis = !showAnalysis"
        >
          <ChevronRight class="h-3.5 w-3.5 transition-transform" :class="showAnalysis ? 'rotate-90' : ''" /> Réflexion
        </button>
      </div>
      <div v-if="showAnalysis" class="mt-4 border-t border-line pt-4 text-sm text-muted">
        <p class="whitespace-pre-line italic">{{ next.analysis }}</p>
        <p class="mt-2 text-[12px] text-faint">{{ next.model }} · {{ time(next.at) }}</p>
      </div>
    </div>

    <ul v-if="insights.length" class="mt-4 space-y-2">
      <li v-for="(i, k) in insights" :key="k" class="flex gap-2 text-[14px] leading-relaxed text-muted">
        <Lightbulb class="mt-0.5 h-4 w-4 shrink-0 text-faint" /> <span>{{ i }}</span>
      </li>
    </ul>
  </section>
</template>
