<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { MoreHorizontal, X } from 'lucide-vue-next'
import { api, parseCommand, isBusy, COMMANDS } from './api.js'

import DumpPanel from './components/DumpPanel.vue'
import AdvisoryHero from './components/AdvisoryHero.vue'
import TaskList from './components/TaskList.vue'
import AgendaList from './components/AgendaList.vue'
import WaitingList from './components/WaitingList.vue'
import TaskDrawer from './components/TaskDrawer.vue'
import TaskDirectory from './components/TaskDirectory.vue'

// ---- Thème (clair / sombre ; sans choix enregistré, on suit le système)
const storedTheme = () => {
  try {
    const t = localStorage.getItem('braindump_theme') || localStorage.getItem('agenda_theme')
    if (t) return t.includes('light') ? 'light' : 'dark'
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
  try { localStorage.setItem('braindump_theme', theme.value) } catch { /* ignoré */ }
  applyTheme()
  showMenu.value = false
}

// ---- État
const dashboard = ref({ next: null, insights: [], quickWins: [], todo: [], waiting: [], done: [], agenda: [], categories: [], status: null })
const dumps = ref([])
const llm = ref(null)
const modeBusy = ref(false)
const showMenu = ref(false)
const showStatus = ref(false)
const showDirectory = ref(false)
const selectedTaskId = ref(null)
const notification = ref(null)
const dumpPanel = ref(null)
const now = ref(Date.now())

const status = computed(() => dashboard.value.status)
const isTest = computed(() => status.value?.mode === 'TEST')
const busy = computed(() => isBusy(status.value))

const allTasks = computed(() => {
  const d = dashboard.value
  return [...(d.next ? [d.next.task] : []), ...d.quickWins, ...d.todo, ...d.waiting, ...d.done]
})
const openCount = computed(() => allTasks.value.filter(t => t.status !== 'DONE').length)
const selectedTask = computed(() => allTasks.value.find(t => t.id === selectedTaskId.value) || null)

const seconds = (iso) => Math.max(0, Math.round((new Date(iso).getTime() - now.value) / 1000))
const plural = (n, word) => `${n} ${word}${n > 1 ? 's' : ''}`

// Une seule ligne, la plus importante d'abord.
const statusLine = computed(() => {
  const s = status.value
  if (!s) return { text: 'Connexion…', tone: 'muted' }
  if (!s.ollama) {
    const queued = s.pending ? ` : ${plural(s.pending, 'dump')} en attente` : ''
    const retry = s.nextRetryAt ? `, nouvel essai dans ${seconds(s.nextRetryAt)} s` : ''
    return { text: `Ollama ne répond pas${queued}${retry}`, tone: 'danger' }
  }
  if (s.processing) return { text: `Tri de ${plural(s.processing, 'dump')}…`, tone: 'busy' }
  if (s.pending) return { text: `${plural(s.pending, 'dump')} en file…`, tone: 'busy' }
  if (s.reflecting) return { text: 'Réflexion en cours…', tone: 'busy' }
  if (s.reflectionAt) return { text: `Réflexion dans ${seconds(s.reflectionAt)} s`, tone: 'busy' }
  if (s.lastError) return { text: `Problème : ${s.lastError}`, tone: 'danger' }
  if (s.missing?.length) {
    return { text: `Modèle absent : lance « ollama pull ${s.missing[0]} » (en attendant : ${s.reflectionModel || 'aucun'})`, tone: 'warn' }
  }
  return { text: `Prêt · triage ${s.triageModel} · réflexion ${s.reflectionModel}`, tone: 'ok' }
})
const dotClass = computed(() => ({
  ok: 'bg-emerald-500', busy: 'bg-accent animate-pulse', warn: 'bg-amber-500', danger: 'bg-danger', muted: 'bg-faint'
})[statusLine.value.tone])

let notificationTimer
const notify = (msg, type = 'success') => {
  notification.value = { msg, type }
  clearTimeout(notificationTimer)
  notificationTimer = setTimeout(() => { notification.value = null }, 5000)
}

// Enveloppe commune : toute erreur devient une notification lisible.
const attempt = async (fn, errorMsg = 'Impossible de joindre le serveur.') => {
  try {
    return await fn()
  } catch (e) {
    console.error(e)
    notify(e.status === 409 ? (e.message || 'Occupé : réessaie dans un instant.') : errorMsg, 'error')
  }
}

const refresh = () => attempt(async () => {
  const [d, list] = await Promise.all([api.get('/api/dashboard'), api.get('/api/dumps?limit=50')])
  dashboard.value = d
  dumps.value = list
})
const loadLlm = async () => { try { llm.value = await api.get('/api/settings/llm') } catch { llm.value = null } }

// ---- Dumps et commandes
const submit = async (text) => {
  const parsed = parseCommand(text)
  if (parsed?.unknown) return notify(`Commande inconnue : ${parsed.unknown}. Tape /aide.`, 'error')
  if (parsed?.command === '/next') return reflect()
  if (parsed?.command === '/test') return toggleMode()
  if (parsed?.command === '/reset') return isTest.value ? resetTest() : notify('/reset ne sert qu\'en mode test.', 'error')
  if (parsed?.command === '/aide') return notify(COMMANDS.map(c => `${c.name} : ${c.help}`).join(' · '))
  await attempt(async () => {
    const dump = await api.post('/api/dumps', { content: text })
    dumps.value = [dump, ...dumps.value]
    await refresh()
  }, "Ton dump n'a pas pu être enregistré. Réessaie.")
}
const retry = (id) => attempt(async () => { await api.post(`/api/dumps/${id}/retry`); await refresh() })
const reflect = () => attempt(async () => {
  await api.post('/api/reflect')
  await refresh()
  notify('Je réfléchis à ta prochaine tâche…')
})

// ---- Actions directes (le serveur relance une réflexion de lui-même)
const act = (fn, msg) => attempt(async () => { await fn(); await refresh(); if (msg) notify(msg) })
const complete = (id) => act(() => api.patch(`/api/tasks/${id}/done`), 'Terminé.')
const snooze = (id, days = 1) => act(() => api.patch(`/api/tasks/${id}/snooze`, { days }), days === 1 ? 'Reporté à demain.' : `Reporté de ${days} jours.`)
const reopen = (id) => act(() => api.patch(`/api/tasks/${id}/reopen`), 'Remis à faire.')
const update = (id, patch) => act(() => api.patch(`/api/tasks/${id}`, patch), 'Enregistré.')
const remove = (id) => act(async () => {
  await api.del(`/api/tasks/${id}`)
  if (selectedTaskId.value === id) selectedTaskId.value = null
}, 'Tâche supprimée.')

const openTask = (id) => {
  if (!id) return
  showDirectory.value = false
  selectedTaskId.value = id
}
const closeOverlays = () => {
  selectedTaskId.value = null
  showDirectory.value = false
  showMenu.value = false
  showStatus.value = false
}

// ---- Mode test : copie de la vraie base. Pas de confirm() : la fenêtre native ne l'implémente pas partout.
const toggleMode = async () => {
  showMenu.value = false
  modeBusy.value = true
  await attempt(async () => {
    await api.put('/api/settings/mode', { mode: isTest.value ? 'REAL' : 'TEST' })
    closeOverlays()
    await refresh()
    notify(isTest.value ? 'Mode test : tu travailles sur une copie de ta base.' : 'Retour à ta vraie base.')
  }, 'Impossible de changer de mode.')
  modeBusy.value = false
}
const resetTest = async () => {
  modeBusy.value = true
  await attempt(async () => {
    await api.post('/api/settings/test/reset')
    closeOverlays()
    await refresh()
    notify('Copie refaite à partir de ta vraie base.')
  }, 'Échec de la réinitialisation.')
  modeBusy.value = false
}

const chooseModel = (role, model) => attempt(async () => {
  llm.value = await api.put(`/api/settings/llm/${role}`, { model })
  await refresh()
  notify(model ? `Modèle de ${role === 'triage' ? 'triage' : 'réflexion'} : ${model}` : 'Choix automatique du modèle.')
}, 'Impossible de changer de modèle.')

// ---- Cycle de vie : rafraîchi toutes les 2 s quand le pipeline travaille, sinon toutes les 30 s.
const onKeydown = (e) => { if (e.key === 'Escape') closeOverlays() }
const closeMenus = () => { showMenu.value = false; showStatus.value = false }
let timer
const tick = async () => {
  now.value = Date.now()
  const elapsed = Date.now() - lastRefresh
  if (busy.value || elapsed > 30_000) {
    lastRefresh = Date.now()
    await refresh()
  }
  timer = setTimeout(tick, busy.value ? 2_000 : 1_000)
}
let lastRefresh = 0

onMounted(async () => {
  applyTheme()
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('click', closeMenus)
  await Promise.all([refresh(), loadLlm()])
  lastRefresh = Date.now()
  timer = setTimeout(tick, 1_000)
})
onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('click', closeMenus)
  clearTimeout(timer)
  clearTimeout(notificationTimer)
})
</script>

<template>
  <div class="flex h-screen flex-col bg-app text-ink">
    <header class="shrink-0 border-b border-line bg-app select-none">
      <div class="flex h-14 items-center justify-between gap-4 px-5">
        <h1 class="shrink-0 text-[16px] font-semibold">Brain Dump</h1>

        <!-- Barre d'état : toujours visible ; un clic montre les modèles -->
        <div class="relative min-w-0 flex-1">
          <button
            class="flex max-w-full items-center gap-2 rounded px-2 py-1 text-[13px] text-muted hover:bg-sunken hover:text-ink"
            :aria-expanded="showStatus"
            @click.stop="showStatus = !showStatus; showMenu = false; loadLlm()"
          >
            <span class="inline-block h-2 w-2 shrink-0 rounded-full" :class="dotClass"></span>
            <span class="truncate" :class="statusLine.tone === 'danger' ? 'text-danger' : ''">{{ statusLine.text }}</span>
          </button>
          <div v-if="showStatus" class="absolute left-0 z-50 mt-1 w-80 rounded-md border border-line bg-surface p-4 text-[13px]" @click.stop>
            <p class="font-semibold text-ink">Ollama {{ status?.ollama ? 'prêt' : 'injoignable' }}</p>
            <p v-if="status?.lastError" class="mt-1 text-danger">{{ status.lastError }}</p>
            <template v-for="role in ['triage', 'reflection']" :key="role">
              <label class="mt-3 block text-[11px] font-semibold uppercase tracking-wider text-faint" :for="`model-${role}`">
                {{ role === 'triage' ? 'Triage (rapide)' : 'Réflexion (profonde)' }}
              </label>
              <select
                :id="`model-${role}`"
                class="mt-1 w-full rounded border border-line bg-app px-2 py-1 text-ink"
                :value="''"
                @change="chooseModel(role, $event.target.value)"
              >
                <option value="">Automatique ({{ role === 'triage' ? status?.triageModel : status?.reflectionModel }})</option>
                <option v-for="m in llm?.installed || []" :key="m" :value="m">{{ m }}</option>
              </select>
            </template>
            <p v-if="status?.missing?.length" class="mt-3 text-muted">
              Conseillé, non installé : <span v-for="m in status.missing" :key="m" class="font-mono">ollama pull {{ m }} </span>
            </p>
          </div>
        </div>

        <nav class="window-no-drag flex shrink-0 items-center gap-1 text-sm">
          <button class="rounded px-3 py-1.5 text-muted transition hover:bg-sunken hover:text-ink" @click="showDirectory = true">
            Tâches <span class="text-faint">{{ openCount }}</span>
          </button>
          <div class="relative">
            <button
              class="rounded p-1.5 text-muted transition hover:bg-sunken hover:text-ink"
              aria-label="Plus d'options"
              :aria-expanded="showMenu"
              @click.stop="showMenu = !showMenu; showStatus = false"
            >
              <MoreHorizontal class="h-5 w-5" />
            </button>
            <div v-if="showMenu" class="absolute right-0 z-50 mt-1 w-60 rounded-md border border-line bg-surface py-1 text-[14px]" @click.stop>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken" @click="refresh(); showMenu = false">Actualiser</button>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken" @click="reflect(); showMenu = false">Et maintenant ? <span class="text-faint">/next</span></button>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken" @click="toggleTheme">{{ theme === 'light' ? 'Thème sombre' : 'Thème clair' }}</button>
              <button class="block w-full px-4 py-2 text-left hover:bg-sunken disabled:opacity-50" :disabled="modeBusy" @click="toggleMode">
                {{ isTest ? 'Quitter le mode test' : 'Mode test (copie de ma base)' }} <span class="text-faint">/test</span>
              </button>
            </div>
          </div>
        </nav>
      </div>
    </header>

    <div v-if="isTest" class="shrink-0 border-b border-amber-500/40 bg-amber-500/10">
      <div class="flex flex-wrap items-center justify-between gap-2 px-5 py-2 text-sm">
        <span>
          <strong>MODE TEST</strong> · copie de ta base<template v-if="status?.testCopiedAt"> du {{ new Date(status.testCopiedAt).toLocaleString('fr-CA', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) }}</template>.
          Ta vraie base n'est pas touchée.
        </span>
        <span class="flex gap-4">
          <button class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50" :disabled="modeBusy" @click="resetTest">Refaire la copie</button>
          <button class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50" :disabled="modeBusy" @click="toggleMode">Quitter</button>
        </span>
      </div>
    </div>

    <!-- Plan à gauche, dumps à droite (empilés sur écran étroit) -->
    <div class="flex min-h-0 flex-1 flex-col lg:flex-row">
      <main class="min-h-0 flex-1 overflow-y-auto">
        <div class="mx-auto max-w-2xl space-y-10 px-5 py-8">
          <AdvisoryHero
            :next="dashboard.next"
            :insights="dashboard.insights"
            :reflecting="!!status?.reflecting"
            @complete="complete" @snooze="snooze" @open="openTask" @reflect="reflect"
          />
          <TaskList title="Quick wins" :tasks="dashboard.quickWins" @complete="complete" @snooze="snooze" @open="openTask" />
          <TaskList title="Ensuite" :tasks="dashboard.todo" empty="Rien d'autre à faire pour l'instant." @complete="complete" @snooze="snooze" @open="openTask" />
          <AgendaList :entries="dashboard.agenda" @open="openTask" />
          <WaitingList :tasks="dashboard.waiting" @reactivate="reopen" @open="openTask" />
        </div>
      </main>

      <aside class="flex h-[60vh] min-h-0 flex-col border-t border-line bg-app lg:h-auto lg:w-[440px] lg:border-l lg:border-t-0 xl:w-[500px]">
        <DumpPanel ref="dumpPanel" :dumps="dumps" @submit="submit" @retry="retry" />
      </aside>
    </div>

    <transition
      enter-active-class="transition ease-out duration-150" enter-from-class="translate-y-2 opacity-0" enter-to-class="translate-y-0 opacity-100"
      leave-active-class="transition ease-in duration-100" leave-from-class="opacity-100" leave-to-class="opacity-0"
    >
      <div
        v-if="notification"
        role="status"
        class="fixed bottom-6 left-1/2 z-50 flex max-w-lg -translate-x-1/2 items-center gap-4 rounded-md px-4 py-3 text-[14px]"
        :class="notification.type === 'error' ? 'bg-danger text-app' : 'bg-ink text-app'"
      >
        <span>{{ notification.msg }}</span>
        <button class="opacity-70 hover:opacity-100" aria-label="Fermer" @click="notification = null"><X class="h-4 w-4" /></button>
      </div>
    </transition>

    <TaskDirectory :open="showDirectory" :tasks="allTasks" @close="showDirectory = false" @select="openTask" />
    <TaskDrawer
      :task="selectedTask"
      @close="selectedTaskId = null"
      @complete="complete"
      @snooze="snooze"
      @reopen="reopen"
      @delete="remove"
      @update="update"
    />
  </div>
</template>
