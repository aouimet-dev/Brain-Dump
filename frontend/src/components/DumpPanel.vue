<script setup>
import { ref, computed, nextTick, onMounted } from 'vue'
import { ArrowUp, RotateCcw } from 'lucide-vue-next'
import { COMMANDS, time } from '../api.js'

// Fil des dumps (le plus récent en premier, comme renvoyé par l'API) ; la zone de texte n'est jamais bloquée.
const props = defineProps({ dumps: { type: Array, default: () => [] } })
const emit = defineEmits(['submit', 'retry'])

const draft = ref('')
const input = ref(null)
const selected = ref(0)

// Autocomplétion des commandes : dès qu'on tape « / » en début de zone.
const suggestions = computed(() => {
  const t = draft.value
  if (!t.startsWith('/') || t.includes(' ') || t.includes('\n')) return []
  return COMMANDS.filter(c => c.name.startsWith(t.toLowerCase()))
})

const submit = () => {
  const text = draft.value.trim()
  if (!text) return
  emit('submit', text)
  draft.value = ''
  nextTick(autosize)
}

const complete = (name) => {
  draft.value = name
  selected.value = 0
  submit()
}

// Entrée envoie, Maj+Entrée = nouvelle ligne ; flèches et Tab dans la liste des commandes.
const onKeydown = (e) => {
  if (suggestions.value.length) {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      const n = suggestions.value.length
      selected.value = (selected.value + (e.key === 'ArrowDown' ? 1 : n - 1)) % n
      return
    }
    if (e.key === 'Tab' || (e.key === 'Enter' && !e.shiftKey && draft.value !== suggestions.value[selected.value]?.name)) {
      e.preventDefault()
      complete(suggestions.value[Math.min(selected.value, suggestions.value.length - 1)].name)
      return
    }
  }
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    submit()
  }
}

const autosize = () => {
  const el = input.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 240)}px`
}

const badge = {
  PENDING: { label: 'En attente', cls: 'text-faint' },
  PROCESSING: { label: 'Tri en cours…', cls: 'text-accent' },
  DONE: { label: 'Trié', cls: 'text-muted' },
  FAILED: { label: 'Non compris', cls: 'text-danger' }
}

onMounted(() => input.value?.focus())
defineExpose({ focus: () => input.value?.focus() })
</script>

<template>
  <section class="flex h-full min-h-0 flex-col" aria-label="Brain dump">
    <form class="relative border-b border-line px-4 pb-3 pt-4" @submit.prevent="submit">
      <div class="flex items-end gap-2 rounded-lg border border-line bg-surface px-3 py-2 focus-within:border-faint">
        <textarea
          ref="input"
          v-model="draft"
          rows="3"
          placeholder="Vide ta tête : tout ce que tu sais, en vrac. « / » pour les commandes."
          class="max-h-[240px] flex-1 resize-none bg-transparent py-1 text-[15px] leading-relaxed text-ink placeholder:text-faint focus:outline-none"
          @keydown="onKeydown"
          @input="autosize(); selected = 0"
        ></textarea>
        <button
          type="submit"
          :disabled="!draft.trim()"
          class="mb-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-md transition disabled:cursor-not-allowed"
          :class="draft.trim() ? 'bg-accent text-accent-ink hover:opacity-90' : 'bg-sunken text-faint'"
          aria-label="Envoyer"
        >
          <ArrowUp class="h-4 w-4" stroke-width="2.5" />
        </button>
      </div>
      <p class="mt-1.5 px-1 text-[12px] text-faint">Entrée pour envoyer · Maj+Entrée pour une nouvelle ligne · tu peux enchaîner sans attendre</p>

      <ul v-if="suggestions.length" class="absolute left-4 right-4 top-full z-30 mt-1 rounded-md border border-line bg-surface py-1 text-[14px]" role="listbox">
        <li v-for="(c, i) in suggestions" :key="c.name" role="option" :aria-selected="i === selected">
          <button
            type="button"
            class="flex w-full gap-3 px-3 py-1.5 text-left"
            :class="i === selected ? 'bg-sunken' : 'hover:bg-sunken'"
            @mousedown.prevent="complete(c.name)"
          >
            <span class="font-mono text-ink">{{ c.name }}</span>
            <span class="text-muted">{{ c.help }}</span>
          </button>
        </li>
      </ul>
    </form>

    <div class="flex-1 space-y-3 overflow-y-auto px-5 py-4" aria-live="polite">
      <div v-if="dumps.length === 0" class="pt-2 text-muted">
        <p class="text-[17px] font-semibold text-ink">Qu'est-ce qui te trotte dans la tête ?</p>
        <p class="mt-2 leading-relaxed">
          Écris tout ce que tu sais, comme ça vient. Je trie en tâches, je les classe, je note qui tu attends
          et je te propose quoi faire ensuite.
        </p>
        <ul class="mt-4 space-y-1.5 text-[14px] text-faint">
          <li>« Renouveler le passeport avant le 20, et appeler le garage pour les pneus »</li>
          <li>« J'attends les chiffres de Paul pour l'estimé Desjardins »</li>
          <li>« Paul m'a envoyé les chiffres. Le garage, c'est réglé. »</li>
        </ul>
      </div>

      <article v-for="d in dumps" :key="d.id" class="rounded-lg border border-line bg-surface px-4 py-3">
        <p class="whitespace-pre-line text-[15px] leading-relaxed text-ink">{{ d.content }}</p>
        <ul v-if="d.changes?.length" class="mt-2 space-y-0.5 border-t border-line pt-2 text-[13px] text-muted">
          <li v-for="(c, i) in d.changes" :key="i">{{ c }}</li>
        </ul>
        <p v-else-if="d.status === 'DONE'" class="mt-2 border-t border-line pt-2 text-[13px] text-faint">Rien à retenir comme tâche.</p>
        <div class="mt-1.5 flex items-center justify-between gap-2 text-[12px]">
          <span :class="badge[d.status]?.cls">
            {{ badge[d.status]?.label }}<template v-if="d.status === 'FAILED' && d.error"> · {{ d.error }}</template>
          </span>
          <span class="flex items-center gap-3 text-faint">
            <button v-if="d.status === 'FAILED'" class="flex items-center gap-1 text-muted hover:text-ink" @click="emit('retry', d.id)">
              <RotateCcw class="h-3 w-3" /> Réessayer
            </button>
            {{ time(d.createdAt) }}
          </span>
        </div>
      </article>
    </div>
  </section>
</template>
