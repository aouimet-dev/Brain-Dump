<script setup>
import { ref, computed, watch, nextTick } from 'vue'
import { X, Search } from 'lucide-vue-next'

const props = defineProps({
  open: {
    type: Boolean,
    default: false
  },
  topics: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['close', 'select'])

const query = ref('')
const statusFilter = ref('ALL')
const searchInput = ref(null)

const filters = [
  { id: 'ALL', label: 'Tous' },
  { id: 'ACTIONABLE', label: 'À faire' },
  { id: 'WAITING', label: 'En attente' },
  { id: 'DONE', label: 'Terminés' }
]

const stateLabel = {
  ACTIONABLE: 'À faire',
  WAITING_ON_OTHER: 'En attente',
  SNOOZED: 'Reporté',
  DONE: 'Terminé'
}

const matchesFilter = (topic) => {
  switch (statusFilter.value) {
    case 'ACTIONABLE': return topic.state === 'ACTIONABLE'
    case 'WAITING': return topic.state === 'WAITING_ON_OTHER' || topic.state === 'SNOOZED'
    case 'DONE': return topic.state === 'DONE'
    default: return true
  }
}

const filtered = computed(() => {
  const q = query.value.trim().toLowerCase()
  return props.topics
    .filter(matchesFilter)
    .filter(t => !q || t.title?.toLowerCase().includes(q) || t.currentSummary?.toLowerCase().includes(q))
    .sort((a, b) => a.title.localeCompare(b.title, 'fr'))
})

const countFor = (filterId) => {
  switch (filterId) {
    case 'ACTIONABLE': return props.topics.filter(t => t.state === 'ACTIONABLE').length
    case 'WAITING': return props.topics.filter(t => t.state === 'WAITING_ON_OTHER' || t.state === 'SNOOZED').length
    case 'DONE': return props.topics.filter(t => t.state === 'DONE').length
    default: return props.topics.length
  }
}

watch(() => props.open, async (isOpen) => {
  if (isOpen) {
    query.value = ''
    statusFilter.value = 'ALL'
    await nextTick()
    searchInput.value?.focus()
  }
})
</script>

<template>
  <div v-if="open" class="fixed inset-0 z-40 flex items-start justify-center px-4 pt-20" role="dialog" aria-label="Tous les projets">
    <div class="absolute inset-0 bg-black/40" @click="emit('close')"></div>

    <div class="relative flex max-h-[70vh] w-full max-w-xl flex-col rounded-md border border-line bg-app">
      <!-- Recherche -->
      <div class="flex items-center gap-3 border-b border-line px-4 py-3">
        <Search class="h-4 w-4 shrink-0 text-faint" />
        <input
          ref="searchInput"
          v-model="query"
          type="text"
          placeholder="Rechercher un projet"
          class="flex-1 bg-transparent text-[16px] text-ink placeholder:text-faint focus:outline-none"
        />
        <button @click="emit('close')" class="rounded p-1 text-faint hover:text-ink" aria-label="Fermer">
          <X class="h-4 w-4" />
        </button>
      </div>

      <!-- Filtres -->
      <div class="flex items-center gap-4 overflow-x-auto border-b border-line px-4 py-2.5 text-sm">
        <button
          v-for="f in filters"
          :key="f.id"
          @click="statusFilter = f.id"
          class="whitespace-nowrap border-b-2 pb-0.5 transition"
          :class="statusFilter === f.id
            ? 'border-ink font-semibold text-ink'
            : 'border-transparent text-muted hover:text-ink'"
        >
          {{ f.label }} <span class="text-faint">{{ countFor(f.id) }}</span>
        </button>
      </div>

      <!-- Liste -->
      <div class="overflow-y-auto p-2">
        <p v-if="filtered.length === 0" class="py-8 text-center text-muted">Aucun projet trouvé.</p>
        <button
          v-for="t in filtered"
          :key="t.id"
          @click="emit('select', t.id)"
          class="flex w-full items-baseline gap-3 rounded px-3 py-2.5 text-left transition hover:bg-sunken"
        >
          <span class="min-w-0 flex-1">
            <span class="block truncate text-[16px] text-ink">{{ t.title }}</span>
            <span v-if="t.currentSummary" class="block truncate text-sm text-muted">{{ t.currentSummary }}</span>
          </span>
          <span class="shrink-0 text-sm text-faint">{{ stateLabel[t.state] || stateLabel.ACTIONABLE }}</span>
        </button>
      </div>
    </div>
  </div>
</template>
