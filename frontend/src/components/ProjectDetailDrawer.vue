<script setup>
import { ref, watch, computed } from 'vue'
import { api, dayLabel, effortLabel } from '../api.js'
import { X, Loader2 } from 'lucide-vue-next'

const props = defineProps({
  topic: {
    type: Object,
    default: null
  }
})

const emit = defineEmits(['close', 'complete', 'snooze', 'reactivate', 'delete'])

const signals = ref([])
const loadingSignals = ref(false)
// Pas de confirm() (inopérant dans WKWebView) : confirmation en deux clics
const confirmingDelete = ref(false)

const stateLabel = {
  ACTIONABLE: 'À faire',
  WAITING_ON_OTHER: 'En attente',
  SNOOZED: 'Reporté',
  DONE: 'Terminé'
}

const priorityLabel = { HIGH: 'Priorité haute', LOW: 'Priorité basse' }

const subtitle = computed(() => [
  stateLabel[props.topic?.state] || stateLabel.ACTIONABLE,
  priorityLabel[props.topic?.priority],
  props.topic?.dueOn ? `Échéance : ${dayLabel(props.topic.dueOn)}` : '',
  effortLabel[props.topic?.effort]
].filter(Boolean).join(' · '))

const formatDateTime = (value) => {
  if (!value) return ''
  return new Date(value).toLocaleString('fr-FR', {
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit'
  })
}

const fetchSignals = async (id) => {
  if (!id) {
    signals.value = []
    return
  }
  try {
    loadingSignals.value = true
    signals.value = await api.get(`/api/topics/${id}/notes`)
  } catch (e) {
    console.error('Erreur de chargement des signaux:', e)
  } finally {
    loadingSignals.value = false
  }
}

// Reload history when switching project or when the project gets updated (new signal)
watch(
  () => [props.topic?.id, props.topic?.updatedAt],
  ([id]) => fetchSignals(id),
  { immediate: true }
)

watch(() => props.topic?.id, () => { confirmingDelete.value = false })
</script>

<template>
  <transition
    enter-active-class="transition ease-out duration-150"
    enter-from-class="opacity-0"
    enter-to-class="opacity-100"
    leave-active-class="transition ease-in duration-100"
    leave-from-class="opacity-100"
    leave-to-class="opacity-0"
  >
    <div v-if="topic" class="fixed inset-0 z-40 flex justify-end" role="dialog" :aria-label="topic.title">
      <div class="absolute inset-0 bg-black/40" @click="emit('close')"></div>

      <aside class="relative flex h-full w-full max-w-md flex-col border-l border-line bg-app">
        <!-- En-tête -->
        <div class="flex items-start justify-between gap-3 border-b border-line px-6 py-5">
          <div class="min-w-0">
            <h2 class="break-words text-xl font-semibold leading-snug text-ink">{{ topic.title }}</h2>
            <p class="mt-1 text-sm text-muted">{{ subtitle }}</p>
          </div>
          <button @click="emit('close')" class="shrink-0 rounded p-1 text-faint hover:text-ink" aria-label="Fermer">
            <X class="h-5 w-5" />
          </button>
        </div>

        <!-- Corps -->
        <div class="flex-1 space-y-7 overflow-y-auto px-6 py-6">
          <!-- Blocage -->
          <p v-if="topic.waitingOn || topic.wakeUpAt" class="rounded-md bg-sunken px-4 py-3 text-[15px] text-ink">
            <template v-if="topic.waitingOn">Attend <strong>{{ topic.waitingOn }}</strong>.</template>
            <template v-if="topic.wakeUpAt"> Réveil le {{ formatDateTime(topic.wakeUpAt) }}.</template>
          </p>

          <section>
            <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">Prochaine étape</h3>
            <p class="mt-2 text-[17px] font-semibold leading-snug text-ink">{{ topic.nextStep || 'À définir : dis-le-moi dans la conversation.' }}</p>
          </section>

          <section>
            <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">Où j'en suis</h3>
            <p class="mt-2 whitespace-pre-line text-[16px] leading-relaxed text-ink">
              {{ topic.summary || "Aucune synthèse pour l'instant." }}
            </p>
            <p v-if="topic.aliases?.length" class="mt-3 text-sm text-muted">Aussi appelé : {{ topic.aliases.join(', ') }}</p>
          </section>

          <section>
            <h3 class="flex items-center gap-2 text-[13px] font-semibold uppercase tracking-wide text-faint">
              Notes
              <span class="font-normal normal-case tracking-normal">· {{ signals.length }}</span>
              <Loader2 v-if="loadingSignals" class="h-3.5 w-3.5 animate-spin" />
            </h3>

            <p v-if="!loadingSignals && signals.length === 0" class="mt-2 text-muted">
              Aucune note pour ce projet.
            </p>

            <ul v-else class="mt-2 divide-y divide-line">
              <li v-for="s in signals" :key="s.id" class="py-3">
                <p class="text-sm text-faint">{{ formatDateTime(s.createdAt) }}</p>
                <p class="mt-0.5 text-[15px] leading-relaxed text-ink">{{ s.content }}</p>
              </li>
            </ul>
          </section>
        </div>

        <!-- Actions -->
        <div class="flex items-center justify-between gap-3 border-t border-line px-6 py-4">
          <div class="text-sm">
            <button
              v-if="!confirmingDelete"
              @click="confirmingDelete = true"
              class="text-faint underline underline-offset-4 hover:text-danger"
            >
              Supprimer
            </button>
            <span v-else class="flex items-center gap-3">
              <button @click="emit('delete', topic.id)" class="font-semibold text-danger underline underline-offset-4">
                Confirmer la suppression
              </button>
              <button @click="confirmingDelete = false" class="text-muted hover:text-ink">Annuler</button>
            </span>
          </div>

          <div class="flex items-center gap-2">
            <button
              v-if="topic.state !== 'ACTIONABLE' && topic.state !== 'DONE'"
              @click="emit('reactivate', topic.id)"
              class="rounded-md border border-line px-4 py-2 font-medium text-muted transition hover:border-faint hover:text-ink"
            >
              Reprendre
            </button>
            <button
              v-if="topic.state === 'ACTIONABLE'"
              @click="emit('snooze', topic.id)"
              class="rounded-md border border-line px-4 py-2 font-medium text-muted transition hover:border-faint hover:text-ink"
            >
              Reporter
            </button>
            <button
              v-if="topic.state !== 'DONE'"
              @click="emit('complete', topic.id)"
              class="rounded-md bg-accent px-4 py-2 font-semibold text-accent-ink transition hover:opacity-90"
            >
              C'est fait
            </button>
            <button
              v-if="topic.state === 'DONE'"
              @click="emit('reactivate', topic.id)"
              class="rounded-md border border-line px-4 py-2 font-medium text-muted transition hover:border-faint hover:text-ink"
            >
              Rouvrir
            </button>
          </div>
        </div>
      </aside>
    </div>
  </transition>
</template>
