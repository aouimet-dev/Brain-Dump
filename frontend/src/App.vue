<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { MoreHorizontal, X } from 'lucide-vue-next'
import { api, streamPost } from './api.js'

import AssistantPanel from './components/AssistantPanel.vue'
import AdvisoryHero from './components/AdvisoryHero.vue'
import ActionableList from './components/ActionableList.vue'
import AgendaList from './components/AgendaList.vue'
import WaitingList from './components/WaitingList.vue'
import ProjectDetailDrawer from './components/ProjectDetailDrawer.vue'
import ProjectDirectory from './components/ProjectDirectory.vue'

// ---- Thème (clair / sombre ; sans choix enregistré, on suit le système)
const storedTheme = () => {
  try {
    const t = localStorage.getItem('agenda_theme')
    if (t) return t === 'light' || t === 'theme-light' ? 'light' : 'dark'
  } catch { /* stockage indisponible */ }
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}
const theme = ref(storedTheme())
const applyTheme = () => {
  document.documentElement.classList.remove('theme-light', 'theme-dark')
  document.documentElement.classList.add(`theme-${theme.value}`)
}
const toggleTheme = () => {
  theme.value = theme.value === 'light' ? 'dark' : 'light'
  try { localStorage.setItem('agenda_theme', theme.value) } catch { /* ignoré */ }
  applyTheme()
  showMenu.value = false
}

// ---- État
const dashboard = ref({ next: null, queue: [], waiting: [], done: [], agenda: [] })
const messages = ref([])
const thinking = ref(false) // occupé : envoi bloqué
const live = ref(null) // message assistant en cours de streaming : { steps, thinking, content }
const llm = ref(null)
const mode = ref('PRODUCTION')
const modeBusy = ref(false)
const isSandbox = computed(() => mode.value === 'TEST_SANDBOX')
const showMenu = ref(false)
const showDirectory = ref(false)
const selectedTopicId = ref(null)
const notification = ref(null)
const assistantPanel = ref(null)

const allTopics = computed(() => [
  ...(dashboard.value.next ? [dashboard.value.next.topic] : []),
  ...dashboard.value.queue.map(r => r.topic),
  ...dashboard.value.waiting,
  ...dashboard.value.done
])
const selectedTopic = computed(() => allTopics.value.find(t => t.id === selectedTopicId.value) || null)

let notificationTimer
const notify = (msg, type = 'success') => {
  notification.value = { msg, type }
  clearTimeout(notificationTimer)
  notificationTimer = setTimeout(() => { notification.value = null }, 4500)
}

// Enveloppe commune : toute erreur réseau devient une notification
const attempt = async (fn, errorMsg = 'Impossible de joindre le serveur.') => {
  try {
    return await fn()
  } catch (e) {
    console.error(e)
    notify(errorMsg, 'error')
  }
}

const loadDashboard = () => attempt(async () => { dashboard.value = await api.get('/api/dashboard') })
const loadMessages = () => attempt(async () => { messages.value = await api.get('/api/assistant/messages?limit=60') })
const loadLlm = async () => { try { llm.value = await api.get('/api/settings/llm') } catch { llm.value = { available: false } } }

const applyTurn = (turn) => {
  messages.value.push(...turn.messages)
  dashboard.value = turn.dashboard
}

// ---- Conversation
// Envoi en flux (SSE) : étapes, réflexion et réponse arrivent dans `live` ; `done` fait foi.
const send = async (content) => {
  if (thinking.value) return
  const now = () => new Date().toISOString()
  const pendingUser = { id: `tmp-${Date.now()}`, role: 'USER', content, changes: [], options: [], createdAt: now() }
  messages.value.push(pendingUser)
  thinking.value = true
  live.value = { steps: [], thinking: '', content: '' }

  let turn = null
  let failure = null
  let received = false // le serveur a répondu : le message est peut-être déjà enregistré
  const onEvent = (fn) => (data) => { received = true; fn(data) }
  try {
    const result = await streamPost('/api/assistant/messages/stream', { content }, {
      step: onEvent(d => live.value.steps.push(d.text)),
      thinking: onEvent(d => { live.value.thinking += d.text }),
      token: onEvent(d => { live.value.content += d.text }),
      done: onEvent(d => { turn = d }),
      error: onEvent(d => { failure = d?.message ? `Une erreur est survenue : ${d.message}` : "Une erreur est survenue pendant le traitement de ton message." })
    })
    if (!turn && !failure && !result.done) failure = 'La connexion a été coupée avant la fin de la réponse.'
  } catch (e) {
    console.error(e)
    failure = e.status === 400
      ? 'Ton message est vide ou trop long (10 000 caractères maximum).'
      : "Ton message n'a pas pu être traité. Réessaie."
  }

  live.value = null
  if (turn) {
    messages.value = messages.value.filter(m => m.id !== pendingUser.id)
    applyTurn(turn)
  } else {
    // Des changements ont pu être appliqués avant l'échec : on recharge l'historique et le plan.
    if (received) await Promise.all([loadMessages(), loadDashboard()])
    messages.value.push({ id: `err-${Date.now()}`, role: 'ASSISTANT', content: failure, error: true, changes: [], options: [], createdAt: now() })
    notify(failure, 'error')
  }
  thinking.value = false
  assistantPanel.value?.focus()
  loadLlm()
}

const choose = async (messageId, option) => {
  thinking.value = true
  await attempt(async () => {
    const turn = await api.post(`/api/assistant/messages/${messageId}/clarify`, { option })
    const question = messages.value.find(m => m.id === messageId)
    if (question) question.options = []
    applyTurn(turn)
  })
  thinking.value = false
}

// ---- Actions directes
const complete = (id) => attempt(async () => { await api.patch(`/api/topics/${id}/done`); await loadDashboard(); notify('Terminé.') })
const snooze = (id, days = 1) => attempt(async () => {
  await api.patch(`/api/topics/${id}/snooze`, { days })
  await loadDashboard()
  notify(days === 1 ? 'Reporté à demain.' : `Reporté de ${days} jours.`)
})
const reactivate = (id) => attempt(async () => {
  await api.patch(`/api/topics/${id}`, { state: 'ACTIONABLE' })
  await loadDashboard()
  notify('Remis dans « Ensuite ».')
})
const remove = (id) => attempt(async () => {
  await api.del(`/api/topics/${id}`)
  if (selectedTopicId.value === id) selectedTopicId.value = null
  await loadDashboard()
  notify('Projet supprimé.')
})

const openTopic = (id) => {
  if (!id) return
  showDirectory.value = false
  selectedTopicId.value = id
}
const closeOverlays = () => {
  selectedTopicId.value = null
  showDirectory.value = false
  showMenu.value = false
}

// ---- Mode test (sandbox). Pas de confirm() : la fenêtre native ne l'implémente pas partout.
const toggleMode = async () => {
  showMenu.value = false
  modeBusy.value = true
  await attempt(async () => {
    mode.value = (await api.put('/api/settings/mode', { mode: isSandbox.value ? 'PRODUCTION' : 'TEST_SANDBOX' })).mode
    closeOverlays()
    await Promise.all([loadDashboard(), loadMessages()])
    notify(isSandbox.value ? 'Mode test : base de démonstration isolée.' : 'Retour à tes vraies données.')
  }, 'Impossible de changer de mode.')
  modeBusy.value = false
}
const resetDemo = async () => {
  modeBusy.value = true
  await attempt(async () => {
    await api.post('/api/settings/sandbox/seed')
    closeOverlays()
    await Promise.all([loadDashboard(), loadMessages()])
    notify('Démo réinitialisée.')
  }, 'Échec de la réinitialisation.')
  modeBusy.value = false
}

const changeModel = async (model) => {
  await attempt(async () => {
    llm.value = await api.put('/api/settings/llm/model', { model })
    notify(`Modèle changé : ${llm.value.model || model}`)
  }, 'Impossible de changer de modèle.')
}

// ---- Cycle de vie
const onKeydown = (e) => { if (e.key === 'Escape') closeOverlays() }
const closeMenu = () => { showMenu.value = false }
let refreshTimer

onMounted(async () => {
  applyTheme()
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('click', closeMenu)
  await attempt(async () => { mode.value = (await api.get('/api/settings/mode')).mode })
  await Promise.all([loadDashboard(), loadMessages(), loadLlm()])
  // Les projets en attente reviennent d'eux-mêmes à leur date de réveil.
  refreshTimer = setInterval(() => { if (!thinking.value) loadDashboard() }, 60_000)
})
onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('click', closeMenu)
  clearInterval(refreshTimer)
  clearTimeout(notificationTimer)
})
</script>

<template>
  <div class="flex h-screen flex-col bg-app text-ink">
    <header class="shrink-0 border-b border-line bg-app select-none">
      <div class="flex h-14 items-center justify-between px-5">
        <h1 class="text-[16px] font-semibold">Agenda Copilot</h1>
        <nav class="window-no-drag flex items-center gap-1 text-sm">
          <button class="rounded px-3 py-1.5 text-muted transition hover:bg-sunken hover:text-ink" @click="showDirectory = true">
            Projets <span class="text-faint">{{ allTopics.length }}</span>
          </button>
          <div class="relative">
            <button
              class="rounded p-1.5 text-muted transition hover:bg-sunken hover:text-ink"
              aria-label="Plus d'options"
              :aria-expanded="showMenu"
              @click.stop="showMenu = !showMenu"
            >
              <MoreHorizontal class="h-5 w-5" />
            </button>
            <div v-if="showMenu" class="absolute right-0 z-50 mt-1 w-56 rounded-md border border-line bg-surface py-1 text-[14px]" @click.stop>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken" @click="loadDashboard(); showMenu = false">Actualiser</button>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken" @click="toggleTheme">
                {{ theme === 'light' ? 'Thème sombre' : 'Thème clair' }}
              </button>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken disabled:opacity-50" :disabled="modeBusy" @click="toggleMode">
                {{ isSandbox ? 'Quitter le mode test' : 'Mode test (démo)' }}
              </button>
              <div v-if="llm?.available && llm?.installed?.length > 1" class="border-t border-line mt-1 pt-1">
                <div class="px-4 py-1.5 text-[11px] font-semibold uppercase tracking-wider text-faint">Modèle IA</div>
                <button
                  v-for="m in llm.installed"
                  :key="m"
                  class="flex w-full items-center justify-between px-4 py-1.5 text-left text-[13px] hover:bg-sunken"
                  :class="m === llm.model ? 'font-semibold text-accent' : 'text-ink'"
                  @click="changeModel(m); showMenu = false"
                >
                  <span>{{ m }}</span>
                  <span v-if="m === llm.model" class="text-[11px]">Actif</span>
                </button>
              </div>
            </div>
          </div>
        </nav>
      </div>
    </header>

    <div v-if="isSandbox" class="shrink-0 border-b border-line bg-sunken">
      <div class="flex flex-wrap items-center justify-between gap-2 px-5 py-2 text-sm">
        <span><strong>Mode test</strong> · base de démonstration, tes vraies données ne sont pas touchées.</span>
        <span class="flex gap-4">
          <button class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50" :disabled="modeBusy" @click="resetDemo">Réinitialiser la démo</button>
          <button class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50" :disabled="modeBusy" @click="toggleMode">Quitter</button>
        </span>
      </div>
    </div>

    <!-- Plan à gauche, agent à droite (empilés sur écran étroit) -->
    <div class="flex min-h-0 flex-1 flex-col lg:flex-row">
      <main class="min-h-0 flex-1 overflow-y-auto">
        <div class="mx-auto max-w-2xl space-y-10 px-5 py-8">
          <AdvisoryHero :next="dashboard.next" @complete="complete" @snooze="snooze" @open="openTopic" />
          <ActionableList v-if="dashboard.next" :items="dashboard.queue" @complete="complete" @snooze="snooze" @open="openTopic" />
          <AgendaList :entries="dashboard.agenda" @open="openTopic" />
          <WaitingList :topics="dashboard.waiting" @reactivate="reactivate" @open="openTopic" />
        </div>
      </main>

      <aside class="flex h-[60vh] min-h-0 flex-col border-t border-line bg-app lg:h-auto lg:w-[440px] lg:border-l lg:border-t-0 xl:w-[500px]">
        <AssistantPanel
          ref="assistantPanel"
          :messages="messages"
          :thinking="thinking"
          :live="live"
          :llm="llm"
          @send="send"
          @choose="choose"
          @open="openTopic"
          @change-model="changeModel"
        />
      </aside>
    </div>

    <transition
      enter-active-class="transition ease-out duration-150" enter-from-class="translate-y-2 opacity-0" enter-to-class="translate-y-0 opacity-100"
      leave-active-class="transition ease-in duration-100" leave-from-class="opacity-100" leave-to-class="opacity-0"
    >
      <div
        v-if="notification"
        role="status"
        class="fixed bottom-6 left-1/2 z-50 flex max-w-md -translate-x-1/2 items-center gap-4 rounded-md px-4 py-3 text-[14px]"
        :class="notification.type === 'error' ? 'bg-danger text-app' : 'bg-ink text-app'"
      >
        <span>{{ notification.msg }}</span>
        <button class="opacity-70 hover:opacity-100" aria-label="Fermer" @click="notification = null"><X class="h-4 w-4" /></button>
      </div>
    </transition>

    <ProjectDirectory :open="showDirectory" :topics="allTopics" @close="showDirectory = false" @select="openTopic" />
    <ProjectDetailDrawer
      :topic="selectedTopic"
      @close="selectedTopicId = null"
      @complete="complete"
      @snooze="snooze"
      @reactivate="reactivate"
      @delete="remove"
    />
  </div>
</template>
