<script setup>
import { Check } from 'lucide-vue-next'
import { dayLabel } from '../api.js'

// Liste de { topic, score, reasons } déjà triée par le moteur de priorités
defineProps({ items: { type: Array, default: () => [] } })
const emit = defineEmits(['complete', 'snooze', 'open'])
</script>

<template>
  <section aria-labelledby="queue-label">
    <h3 id="queue-label" class="text-[13px] font-semibold uppercase tracking-wide text-faint">
      Ensuite <span class="ml-1 font-normal normal-case tracking-normal">· {{ items.length }}</span>
    </h3>
    <p v-if="items.length === 0" class="mt-3 text-muted">Rien d'autre à faire pour l'instant.</p>

    <ul v-else class="mt-2 divide-y divide-line border-y border-line">
      <li v-for="{ topic, reasons } in items" :key="topic.id" class="group flex items-start gap-3 py-3.5">
        <button
          class="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full border border-faint text-transparent transition hover:border-accent hover:text-accent"
          :aria-label="`Marquer « ${topic.title} » comme fait`"
          @click="emit('complete', topic.id)"
        >
          <Check class="h-3.5 w-3.5" stroke-width="3" />
        </button>
        <button class="min-w-0 flex-1 text-left" @click="emit('open', topic.id)">
          <span class="block break-words text-[16px] font-medium leading-snug text-ink">{{ topic.title }}</span>
          <span class="mt-0.5 block text-[14px] leading-snug text-muted line-clamp-2">
            {{ topic.nextStep || topic.summary || reasons[0] }}
          </span>
        </button>
        <div class="flex shrink-0 items-center gap-3 pt-0.5 text-sm">
          <span v-if="topic.dueOn" class="text-faint">{{ dayLabel(topic.dueOn) }}</span>
          <button
            class="text-muted underline underline-offset-4 opacity-0 transition hover:text-ink focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100"
            @click="emit('snooze', topic.id)"
          >
            Reporter
          </button>
        </div>
      </li>
    </ul>
  </section>
</template>
