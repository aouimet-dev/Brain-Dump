<script setup>
import { computed } from 'vue'
import { dayLabel } from '../api.js'

// Entrées { date, kind: DUE | WAKE_UP, topicId, title }
const props = defineProps({ entries: { type: Array, default: () => [] } })
const emit = defineEmits(['open'])

const today = new Date().toLocaleDateString('en-CA') // AAAA-MM-JJ local
const days = computed(() => {
  const groups = new Map()
  for (const e of props.entries) {
    const key = e.date < today ? 'late' : e.date
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key).push(e)
  }
  return [...groups].map(([key, items]) => ({ key, label: key === 'late' ? 'En retard' : dayLabel(key), items }))
})
</script>

<template>
  <section aria-labelledby="agenda-label">
    <h3 id="agenda-label" class="text-[13px] font-semibold uppercase tracking-wide text-faint">Horaire · 2 semaines</h3>
    <p v-if="entries.length === 0" class="mt-3 text-muted">Aucune échéance ni retour prévu.</p>
    <dl v-else class="mt-2 divide-y divide-line border-y border-line">
      <div v-for="d in days" :key="d.key" class="flex gap-4 py-2.5">
        <dt class="w-28 shrink-0 text-sm" :class="d.key === 'late' ? 'font-semibold text-danger' : 'text-muted'">{{ d.label }}</dt>
        <dd class="min-w-0 flex-1 space-y-1">
          <button v-for="e in d.items" :key="e.kind + e.topicId" class="block text-left text-[15px] text-ink hover:underline underline-offset-4" @click="emit('open', e.topicId)">
            <span class="text-faint">{{ e.kind === 'DUE' ? 'Échéance' : 'Retour' }} · </span>{{ e.title }}
          </button>
        </dd>
      </div>
    </dl>
  </section>
</template>
