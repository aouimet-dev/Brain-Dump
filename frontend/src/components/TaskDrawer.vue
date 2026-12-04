<script setup>
import { ref, watch, computed } from 'vue'
import { X } from 'lucide-vue-next'
import { dayLabel } from '../api.js'

const props = defineProps({ task: { type: Object, default: null } })
const emit = defineEmits(['close', 'complete', 'snooze', 'reopen', 'delete', 'update'])

// Pas de confirm() (inopérant dans WKWebView) : confirmation en deux clics
const confirmingDelete = ref(false)
const category = ref('')
watch(() => props.task?.id, () => {
  confirmingDelete.value = false
  category.value = props.task?.category || ''
}, { immediate: true })

const statusLabel = { TODO: 'À faire', WAITING: 'En attente', DONE: 'Terminée' }
const subtitle = computed(() => [
  statusLabel[props.task?.status],
  props.task?.dueOn ? `Échéance : ${dayLabel(props.task.dueOn)}` : '',
  props.task?.quick ? 'Rapide' : ''
].filter(Boolean).join(' · '))

const formatDateTime = (value) => value
  ? new Date(value).toLocaleString('fr-CA', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })
  : ''

const saveCategory = () => {
  if (category.value.trim() !== (props.task.category || '')) emit('update', props.task.id, { category: category.value.trim() })
}
</script>

<template>
  <transition
    enter-active-class="transition ease-out duration-150" enter-from-class="opacity-0" enter-to-class="opacity-100"
    leave-active-class="transition ease-in duration-100" leave-from-class="opacity-100" leave-to-class="opacity-0"
  >
    <div v-if="task" class="fixed inset-0 z-40 flex justify-end" role="dialog" :aria-label="task.title">
      <div class="absolute inset-0 bg-black/40" @click="emit('close')"></div>

      <aside class="relative flex h-full w-full max-w-md flex-col border-l border-line bg-app">
        <div class="flex items-start justify-between gap-3 border-b border-line px-6 py-5">
          <div class="min-w-0">
            <h2 class="break-words text-xl font-semibold leading-snug text-ink">{{ task.title }}</h2>
            <p class="mt-1 text-sm text-muted">{{ subtitle }}</p>
          </div>
          <button class="shrink-0 rounded p-1 text-faint hover:text-ink" aria-label="Fermer" @click="emit('close')">
            <X class="h-5 w-5" />
          </button>
        </div>

        <div class="flex-1 space-y-7 overflow-y-auto px-6 py-6">
          <p v-if="task.status === 'WAITING'" class="rounded-md bg-sunken px-4 py-3 text-[15px] text-ink">
            <template v-if="task.waitingOn">Attend <strong>{{ task.waitingOn }}</strong>.</template>
            <template v-else>Reportée.</template>
            <template v-if="task.wakeUpAt"> Retour le {{ formatDateTime(task.wakeUpAt) }}.</template>
          </p>

          <section>
            <label for="task-category" class="text-[13px] font-semibold uppercase tracking-wide text-faint">Catégorie</label>
            <input
              id="task-category"
              v-model="category"
              class="mt-2 w-full rounded-md border border-line bg-surface px-3 py-2 text-[15px] text-ink focus:border-faint focus:outline-none"
              placeholder="Sans catégorie"
              @blur="saveCategory"
              @keydown.enter.prevent="saveCategory"
            />
          </section>

          <section>
            <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">Ce que j'en sais</h3>
            <p class="mt-2 whitespace-pre-line text-[16px] leading-relaxed text-ink">{{ task.summary || 'Rien de plus que le titre pour l\'instant.' }}</p>
          </section>

          <section v-if="task.notes">
            <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">Notes récentes</h3>
            <p class="mt-1 text-[12px] text-faint">Elles seront fusionnées dans le résumé à la prochaine réflexion.</p>
            <p class="mt-2 whitespace-pre-line text-[15px] leading-relaxed text-muted">{{ task.notes }}</p>
          </section>

          <p class="text-[12px] text-faint">Créée le {{ formatDateTime(task.createdAt) }} · modifiée le {{ formatDateTime(task.updatedAt) }}</p>
        </div>

        <div class="flex items-center justify-between gap-3 border-t border-line px-6 py-4">
          <div class="text-sm">
            <button v-if="!confirmingDelete" class="text-faint underline underline-offset-4 hover:text-danger" @click="confirmingDelete = true">Supprimer</button>
            <span v-else class="flex items-center gap-3">
              <button class="font-semibold text-danger underline underline-offset-4" @click="emit('delete', task.id)">Confirmer</button>
              <button class="text-muted hover:text-ink" @click="confirmingDelete = false">Annuler</button>
            </span>
          </div>

          <div class="flex items-center gap-2">
            <button
              v-if="task.status !== 'TODO'"
              class="rounded-md border border-line px-4 py-2 font-medium text-muted transition hover:border-faint hover:text-ink"
              @click="emit('reopen', task.id)"
            >
              {{ task.status === 'DONE' ? 'Rouvrir' : 'Reprendre' }}
            </button>
            <button
              v-if="task.status === 'TODO'"
              class="rounded-md border border-line px-4 py-2 font-medium text-muted transition hover:border-faint hover:text-ink"
              @click="emit('snooze', task.id)"
            >
              Reporter
            </button>
            <button
              v-if="task.status !== 'DONE'"
              class="rounded-md bg-accent px-4 py-2 font-semibold text-accent-ink transition hover:opacity-90"
              @click="emit('complete', task.id)"
            >
              C'est fait
            </button>
          </div>
        </div>
      </aside>
    </div>
  </transition>
</template>
