<script setup>
import { ref, computed, nextTick, watch, onMounted } from 'vue'
import { ArrowUp, ChevronDown, ChevronRight, Check } from 'lucide-vue-next'

const props = defineProps({
  messages: { type: Array, default: () => [] },
  thinking: { type: Boolean, default: false },
  // Message assistant en cours de streaming : { steps: string[], thinking: string, content: string }
  live: { type: Object, default: null },
  llm: { type: Object, default: null }
})
const emit = defineEmits(['send', 'choose', 'open', 'change-model'])

const onModelChange = (e) => {
  const model = e.target.value
  if (model && model !== props.llm?.model) {
    emit('change-model', model)
  }
}

const draft = ref('')
const thread = ref(null)
const input = ref(null)
const canSend = computed(() => draft.value.trim().length > 0 && !props.thinking)

// Seule la dernière question en suspens accepte une réponse par bouton.
const openQuestionId = computed(() => {
  const last = props.messages[props.messages.length - 1]
  return last?.role === 'ASSISTANT' && last.options?.length ? last.id : null
})

const send = () => {
  if (!canSend.value) return
  emit('send', draft.value.trim())
  draft.value = ''
  nextTick(autosize)
}

// Entrée envoie, Maj+Entrée = nouvelle ligne (ignoré pendant une composition IME)
const onKeydown = (e) => {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    send()
  }
}

const autosize = () => {
  const el = input.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 200)}px`
}

// Bloc « Réflexion » : replié par défaut, à chaque nouvelle réponse.
const showReflection = ref(false)
watch(() => !!props.live, () => { showReflection.value = false })

const scrollToEnd = () => nextTick(() => {
  if (thread.value) thread.value.scrollTop = thread.value.scrollHeight
})
// Pendant le flux, on ne suit le bas que si l'utilisateur n'a pas remonté dans la conversation.
const nearEnd = () => {
  const el = thread.value
  return !el || el.scrollHeight - el.scrollTop - el.clientHeight < 120
}
watch(() => [props.messages.length, props.thinking, !!props.live], scrollToEnd)
watch(
  () => [props.live?.steps.length, props.live?.thinking.length, props.live?.content.length, showReflection.value],
  () => { if (props.live && nearEnd()) scrollToEnd() },
  { flush: 'pre' }
)
onMounted(() => { scrollToEnd(); input.value?.focus() })

const changeVerb = {
  CREATED: 'Créé', UPDATED: 'Mis à jour', WAITING: 'En attente', POSTPONED: 'Reporté',
  COMPLETED: 'Terminé', REOPENED: 'Rouvert', RENAMED: 'Renommé', CLEARED: 'Effacé', ALIASED: 'Alias', MERGED: 'Fusionné', DELETED: 'Supprimé'
}

const time = (iso) => new Date(iso).toLocaleTimeString('fr-CA', { hour: '2-digit', minute: '2-digit' })

defineExpose({ focus: () => input.value?.focus() })
</script>

<template>
  <section class="flex h-full min-h-0 flex-col" aria-label="Conversation avec ton agent">
    <div ref="thread" class="flex-1 space-y-4 overflow-y-auto px-5 py-5" :aria-live="live ? 'off' : 'polite'">
      <div v-if="messages.length === 0" class="pt-6 text-muted">
        <p class="text-[17px] font-semibold text-ink">Dis-moi ce qui se passe.</p>
        <p class="mt-2 leading-relaxed">
          Je m'occupe de comprendre de quel projet tu parles, de le créer au besoin, de noter qui tu attends
          et de te dire quoi faire ensuite.
        </p>
        <ul class="mt-4 space-y-1.5 text-[14px] text-faint">
          <li>« Pas de dispo de CSI pour les qualifs de BIG cette semaine »</li>
          <li>« Nouveau projet : migration Postgres, à livrer le 15 »</li>
          <li>« J'ai fini la revue de code d'ABR »</li>
          <li>« Je fais quoi maintenant ? »</li>
        </ul>
      </div>

      <div
        v-for="m in messages"
        :key="m.id"
        class="flex"
        :class="m.role === 'USER' ? 'justify-end' : 'justify-start'"
      >
        <div
          class="max-w-[88%] rounded-lg px-4 py-2.5 text-[15px] leading-relaxed"
          :class="m.role === 'USER' ? 'bg-sunken text-ink whitespace-pre-line' : m.error ? 'border border-danger bg-surface text-danger' : 'border border-line bg-surface text-ink'"
          :role="m.error ? 'alert' : undefined"
        >
          <p>{{ m.content }}</p>

          <ul v-if="m.changes?.length" class="mt-2 space-y-1 border-t border-line pt-2 text-[13px]">
            <li v-for="(c, i) in m.changes" :key="i">
              <button
                class="text-left"
                :class="c.topicId ? 'hover:underline underline-offset-4' : 'cursor-default'"
                :disabled="!c.topicId"
                @click="emit('open', c.topicId)"
              >
                <span class="font-semibold">{{ c.title }}</span>
                <span class="text-faint"> · {{ changeVerb[c.kind] }}</span>
                <span v-if="c.detail && c.detail !== 'Mis à jour' && c.detail !== 'Nouveau projet' && c.detail !== 'Terminé'"
                      class="block text-muted">{{ c.detail }}</span>
              </button>
            </li>
          </ul>

          <div v-if="m.options?.length" class="mt-3 flex flex-wrap gap-2">
            <button
              v-for="(o, i) in m.options"
              :key="i"
              :disabled="m.id !== openQuestionId || thinking"
              class="rounded-md border px-3 py-1 text-[14px] transition disabled:opacity-50"
              :class="o.topicId ? 'border-accent text-accent hover:bg-accent hover:text-accent-ink' : 'border-line text-muted hover:text-ink'"
              @click="emit('choose', m.id, i)"
            >
              {{ o.label }}
            </button>
          </div>

          <p class="mt-1 text-right text-[11px] text-faint">{{ time(m.createdAt) }}</p>
        </div>
      </div>

      <!-- Réponse en cours : étapes, réflexion repliable, texte qui s'écrit -->
      <div v-if="live" class="flex justify-start">
        <div class="w-full max-w-[88%] rounded-lg border border-line bg-surface px-4 py-2.5 text-[15px] leading-relaxed text-ink" aria-label="Réponse en cours">
          <ul v-if="live.steps.length" class="space-y-1 text-[13px]">
            <li
              v-for="(s, i) in live.steps"
              :key="i"
              class="flex items-start gap-1.5"
              :class="i === live.steps.length - 1 && !live.content ? 'text-ink' : 'text-faint'"
            >
              <Check v-if="i < live.steps.length - 1 || live.content" class="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span v-else class="mt-1.5 inline-block h-1.5 w-1.5 shrink-0 animate-pulse rounded-full bg-accent"></span>
              <span>{{ s }}</span>
            </li>
          </ul>

          <div v-if="live.thinking" class="mt-2">
            <button
              type="button"
              class="flex items-center gap-1 text-[13px] text-muted hover:text-ink"
              :aria-expanded="showReflection"
              @click="showReflection = !showReflection"
            >
              <ChevronRight class="h-3.5 w-3.5 transition-transform" :class="showReflection ? 'rotate-90' : ''" />
              Réflexion
            </button>
            <p
              v-if="showReflection"
              class="mt-1 max-h-48 overflow-y-auto whitespace-pre-wrap border-l-2 border-line pl-3 text-[13px] italic text-muted"
            >{{ live.thinking }}</p>
          </div>

          <p v-if="live.content" class="whitespace-pre-line" :class="live.steps.length || live.thinking ? 'mt-2' : ''">{{ live.content }}</p>
          <span v-else-if="!live.steps.length" class="inline-flex gap-1 text-muted" aria-label="L'agent réfléchit">
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint"></span>
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint [animation-delay:150ms]"></span>
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint [animation-delay:300ms]"></span>
          </span>
        </div>
      </div>

      <div v-else-if="thinking" class="flex justify-start">
        <div class="rounded-lg border border-line bg-surface px-4 py-2.5 text-[15px] text-muted">
          <span class="inline-flex gap-1" aria-label="L'agent réfléchit">
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint"></span>
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint [animation-delay:150ms]"></span>
            <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-faint [animation-delay:300ms]"></span>
          </span>
        </div>
      </div>
    </div>

    <form class="border-t border-line px-4 pb-3 pt-3" @submit.prevent="send">
      <div class="flex items-end gap-2 rounded-lg border border-line bg-surface px-3 py-2 focus-within:border-faint">
        <textarea
          ref="input"
          v-model="draft"
          rows="1"
          :placeholder="openQuestionId ? 'Réponds ou choisis ci-dessus…' : 'Écris à ton agent…'"
          class="max-h-[200px] flex-1 resize-none bg-transparent py-1 text-[15px] leading-relaxed text-ink placeholder:text-faint focus:outline-none"
          @keydown="onKeydown"
          @input="autosize"
        ></textarea>
        <button
          type="submit"
          :disabled="!canSend"
          class="mb-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-md transition disabled:cursor-not-allowed"
          :class="canSend ? 'bg-accent text-accent-ink hover:opacity-90' : 'bg-sunken text-faint'"
          aria-label="Envoyer"
        >
          <ArrowUp class="h-4 w-4" stroke-width="2.5" />
        </button>
      </div>
      <div class="mt-1.5 flex flex-wrap items-center justify-between gap-1 px-1 text-[12px] text-faint">
        <template v-if="llm === null">
          <span>Connexion…</span>
        </template>
        <template v-else-if="llm.available && llm.model">
          <div class="flex items-center gap-1.5">
            <span>Modèle local :</span>
            <div v-if="llm.installed?.length > 1" class="relative inline-flex items-center">
              <select
                :value="llm.model"
                class="cursor-pointer appearance-none rounded border border-line bg-surface py-0.5 pl-1.5 pr-5 text-[12px] font-medium text-ink transition hover:border-faint focus:border-accent focus:outline-none"
                aria-label="Choisir le modèle de langage"
                @change="onModelChange"
              >
                <option v-for="m in llm.installed" :key="m" :value="m">{{ m }}</option>
                <option v-if="llm.model && !llm.installed?.includes(llm.model)" :value="llm.model">{{ llm.model }}</option>
              </select>
              <ChevronDown class="pointer-events-none absolute right-1 h-3 w-3 text-faint" />
            </div>
            <span v-else class="font-medium text-ink">{{ llm.model }}</span>
          </div>
        </template>
        <template v-else>
          <span>Ollama hors ligne : compréhension simplifiée (en-têtes « PROJET - … » et noms connus)</span>
        </template>
      </div>
    </form>
  </section>
</template>
