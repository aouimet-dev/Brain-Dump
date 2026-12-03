<script setup>
import { ref } from 'vue'
import { ChevronRight } from 'lucide-vue-next'

defineProps({
  topics: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['reactivate', 'open'])

// Replié par défaut : ce n'est pas ce qu'il y a à faire
const expanded = ref(false)

const formatWakeUp = (wakeUpAt) => {
  if (!wakeUpAt) return ''
  const date = new Date(wakeUpAt)
  const diffDays = Math.ceil((date - new Date()) / (1000 * 60 * 60 * 24))
  if (diffDays <= 0) return "Réveil aujourd'hui"
  if (diffDays === 1) return 'Réveil demain'
  return `Réveil dans ${diffDays} j`
}

const detail = (item) => [
  item.waitingOn ? `Attend ${item.waitingOn}` : '',
  formatWakeUp(item.wakeUpAt)
].filter(Boolean).join(' · ')
</script>

<template>
  <section aria-labelledby="waiting-label">
    <h3 id="waiting-label" class="text-[13px] font-semibold uppercase tracking-wide text-faint">
      <button
        @click="expanded = !expanded"
        class="flex items-center gap-1 uppercase tracking-wide hover:text-ink"
        :aria-expanded="expanded"
      >
        <ChevronRight class="h-4 w-4 transition-transform" :class="{ 'rotate-90': expanded }" />
        En attente
        <span class="ml-1 font-normal normal-case tracking-normal">· {{ topics.length }}</span>
      </button>
    </h3>

    <template v-if="expanded">
      <p v-if="topics.length === 0" class="mt-3 text-muted">Rien en attente.</p>

      <ul v-else class="mt-2 divide-y divide-line border-y border-line">
        <li v-for="item in topics" :key="item.id" class="group flex items-start gap-3 py-3.5">
          <button class="min-w-0 flex-1 text-left" @click="emit('open', item.id)">
            <span class="block text-[16px] font-medium leading-snug text-ink break-words">{{ item.title }}</span>
            <span v-if="detail(item)" class="mt-0.5 block text-[14px] text-muted">{{ detail(item) }}</span>
          </button>
          <button
            @click="emit('reactivate', item.id)"
            class="shrink-0 pt-0.5 text-sm text-muted underline underline-offset-4 opacity-0 transition hover:text-ink focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100"
            title="Repasser dans « Ensuite »"
          >
            Reprendre
          </button>
        </li>
      </ul>
    </template>
  </section>
</template>
