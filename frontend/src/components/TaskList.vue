<script setup>
import { Check } from 'lucide-vue-next'
import { dayLabel } from '../api.js'

defineProps({
  title: { type: String, required: true },
  tasks: { type: Array, default: () => [] },
  empty: { type: String, default: '' }
})
const emit = defineEmits(['complete', 'snooze', 'open'])
</script>

<template>
  <section v-if="tasks.length || empty">
    <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">
      {{ title }} <span class="ml-1 font-normal normal-case tracking-normal">· {{ tasks.length }}</span>
    </h3>
    <p v-if="tasks.length === 0" class="mt-3 text-muted">{{ empty }}</p>

    <ul v-else class="mt-2 divide-y divide-line border-y border-line">
      <li v-for="task in tasks" :key="task.id" class="group flex items-start gap-3 py-3.5">
        <button
          class="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full border border-faint text-transparent transition hover:border-accent hover:text-accent"
          :aria-label="`Marquer « ${task.title} » comme fait`"
          @click="emit('complete', task.id)"
        >
          <Check class="h-3.5 w-3.5" stroke-width="3" />
        </button>
        <button class="min-w-0 flex-1 text-left" @click="emit('open', task.id)">
          <span class="block break-words text-[16px] font-medium leading-snug text-ink">{{ task.title }}</span>
          <span class="mt-0.5 block text-[13px] leading-snug text-faint">
            {{ task.category || 'Sans catégorie' }}<template v-if="task.summary"> · <span class="text-muted">{{ task.summary }}</span></template>
          </span>
        </button>
        <div class="flex shrink-0 items-center gap-3 pt-0.5 text-sm">
          <span v-if="task.dueOn" class="text-faint">{{ dayLabel(task.dueOn) }}</span>
          <button
            class="text-muted underline underline-offset-4 opacity-0 transition hover:text-ink focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100"
            @click="emit('snooze', task.id)"
          >
            Reporter
          </button>
        </div>
      </li>
    </ul>
  </section>
</template>
