<script setup>
import { Check } from 'lucide-vue-next'

defineProps({
  topics: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['complete', 'snooze', 'open'])

const effortLabel = { QUICK_WIN: '~15 min', DEEP_WORK: 'Long' }
</script>

<template>
  <section aria-labelledby="queue-label">
    <h3 id="queue-label" class="text-[13px] font-semibold uppercase tracking-wide text-faint">
      Ensuite
      <span class="ml-1 font-normal normal-case tracking-normal">· {{ topics.length }}</span>
    </h3>

    <p v-if="topics.length === 0" class="mt-3 text-muted">
      Rien d'autre à faire pour l'instant.
    </p>

    <ul v-else class="mt-2 divide-y divide-line border-y border-line">
      <li
        v-for="item in topics"
        :key="item.id"
        class="group flex items-start gap-3 py-3.5"
      >
        <!-- Terminer en un clic -->
        <button
          @click="emit('complete', item.id)"
          class="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full border border-faint text-transparent transition hover:border-accent hover:text-accent"
          :aria-label="`Marquer « ${item.title} » comme fait`"
          title="Marquer fait"
        >
          <Check class="h-3.5 w-3.5" stroke-width="3" />
        </button>

        <!-- Contenu : ouvre le détail -->
        <button class="min-w-0 flex-1 text-left" @click="emit('open', item.id)">
          <span class="block text-[16px] font-medium leading-snug text-ink break-words">{{ item.title }}</span>
          <span
            v-if="item.currentSummary"
            class="mt-0.5 block text-[14px] leading-snug text-muted line-clamp-2"
          >
            {{ item.currentSummary }}
          </span>
        </button>

        <div class="flex shrink-0 items-center gap-3 pt-0.5 text-sm">
          <span v-if="effortLabel[item.estimatedEffort]" class="text-faint">
            {{ effortLabel[item.estimatedEffort] }}
          </span>
          <button
            @click="emit('snooze', item.id)"
            class="text-muted underline underline-offset-4 opacity-0 transition hover:text-ink focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100"
          >
            Reporter
          </button>
        </div>
      </li>
    </ul>
  </section>
</template>
