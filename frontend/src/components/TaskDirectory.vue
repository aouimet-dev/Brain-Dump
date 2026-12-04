<script setup>
import { ref, computed, watch, nextTick } from 'vue'
import { X, Search } from 'lucide-vue-next'

const props = defineProps({
  open: { type: Boolean, default: false },
  tasks: { type: Array, default: () => [] }
})
const emit = defineEmits(['close', 'select'])

const query = ref('')
const statusFilter = ref('OPEN')
const searchInput = ref(null)

const filters = [
  { id: 'OPEN', label: 'Ouvertes', match: t => t.status !== 'DONE' },
  { id: 'TODO', label: 'À faire', match: t => t.status === 'TODO' },
  { id: 'WAITING', label: 'En attente', match: t => t.status === 'WAITING' },
  { id: 'DONE', label: 'Terminées', match: t => t.status === 'DONE' }
]
const statusLabel = { TODO: 'À faire', WAITING: 'En attente', DONE: 'Terminée' }

// Regroupées par catégorie (la plus fournie d'abord), triées par titre dans chaque groupe.
const groups = computed(() => {
  const q = query.value.trim().toLowerCase()
  const match = filters.find(f => f.id === statusFilter.value).match
  const byCategory = new Map()
  for (const t of props.tasks.filter(match)) {
    if (q && !`${t.title} ${t.summary || ''} ${t.category || ''}`.toLowerCase().includes(q)) continue
    const key = t.category || 'Sans catégorie'
    if (!byCategory.has(key)) byCategory.set(key, [])
    byCategory.get(key).push(t)
  }
  return [...byCategory]
    .map(([name, items]) => ({ name, items: items.sort((a, b) => a.title.localeCompare(b.title, 'fr')) }))
    .sort((a, b) => b.items.length - a.items.length || a.name.localeCompare(b.name, 'fr'))
})

const countFor = (f) => props.tasks.filter(f.match).length

watch(() => props.open, async (isOpen) => {
  if (isOpen) {
    query.value = ''
    statusFilter.value = 'OPEN'
    await nextTick()
    searchInput.value?.focus()
  }
})
</script>

<template>
  <div v-if="open" class="fixed inset-0 z-40 flex items-start justify-center px-4 pt-20" role="dialog" aria-label="Toutes les tâches">
    <div class="absolute inset-0 bg-black/40" @click="emit('close')"></div>

    <div class="relative flex max-h-[70vh] w-full max-w-xl flex-col rounded-md border border-line bg-app">
      <div class="flex items-center gap-3 border-b border-line px-4 py-3">
        <Search class="h-4 w-4 shrink-0 text-faint" />
        <input
          ref="searchInput"
          v-model="query"
          type="text"
          placeholder="Rechercher une tâche ou une catégorie"
          class="flex-1 bg-transparent text-[16px] text-ink placeholder:text-faint focus:outline-none"
        />
        <button class="rounded p-1 text-faint hover:text-ink" aria-label="Fermer" @click="emit('close')">
          <X class="h-4 w-4" />
        </button>
      </div>

      <div class="flex items-center gap-4 overflow-x-auto border-b border-line px-4 py-2.5 text-sm">
        <button
          v-for="f in filters"
          :key="f.id"
          class="whitespace-nowrap border-b-2 pb-0.5 transition"
          :class="statusFilter === f.id ? 'border-ink font-semibold text-ink' : 'border-transparent text-muted hover:text-ink'"
          @click="statusFilter = f.id"
        >
          {{ f.label }} <span class="text-faint">{{ countFor(f) }}</span>
        </button>
      </div>

      <div class="overflow-y-auto p-2">
        <p v-if="groups.length === 0" class="py-8 text-center text-muted">Aucune tâche trouvée.</p>
        <div v-for="g in groups" :key="g.name" class="mb-2">
          <p class="px-3 pb-1 pt-2 text-[12px] font-semibold uppercase tracking-wide text-faint">{{ g.name }} · {{ g.items.length }}</p>
          <button
            v-for="t in g.items"
            :key="t.id"
            class="flex w-full items-baseline gap-3 rounded px-3 py-2 text-left transition hover:bg-sunken"
            @click="emit('select', t.id)"
          >
            <span class="min-w-0 flex-1">
              <span class="block truncate text-[16px] text-ink">{{ t.title }}</span>
              <span v-if="t.summary" class="block truncate text-sm text-muted">{{ t.summary }}</span>
            </span>
            <span class="shrink-0 text-sm text-faint">{{ statusLabel[t.status] }}</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
