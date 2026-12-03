<script setup>
import { ref, onMounted, onUnmounted, computed } from 'vue'
import { MoreHorizontal, X } from 'lucide-vue-next'

import AdvisoryHero from './components/AdvisoryHero.vue'
import BrainDumpInput from './components/BrainDumpInput.vue'
import ActionableList from './components/ActionableList.vue'
import WaitingList from './components/WaitingList.vue'
import ProjectDetailDrawer from './components/ProjectDetailDrawer.vue'
import ProjectDirectory from './components/ProjectDirectory.vue'

// Deux thèmes : clair / sombre. Sans choix enregistré, on suit le système.
// Anciennes valeurs (theme-slate, theme-midnight…) : tout ce qui n'est pas « clair » devient sombre.
const readStoredTheme = () => {
  const stored = localStorage.getItem('agenda_theme')
  if (!stored) return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
  return stored === 'light' || stored === 'theme-light' ? 'light' : 'dark'
}

const currentTheme = ref(readStoredTheme())
const showMenu = ref(false)

const applyTheme = () => {
  const root = document.documentElement
  root.classList.remove('theme-light', 'theme-dark')
  root.classList.add(`theme-${currentTheme.value}`)
}

const toggleTheme = () => {
  currentTheme.value = currentTheme.value === 'light' ? 'dark' : 'light'
  localStorage.setItem('agenda_theme', currentTheme.value)
  applyTheme()
  showMenu.value = false
}

const dashboard = ref({
  activeAdvisory: null,
  actionableTopics: [],
  waitingTopics: [],
  doneTopics: [],
  recentSignals: []
})

const loading = ref(false)
const refreshing = ref(false)
const showRecentSignals = ref(false)
const notification = ref(null)
const selectedTopicId = ref(null)
const showDirectory = ref(false)

const mode = ref('PRODUCTION')
const modeBusy = ref(false)
const isSandbox = computed(() => mode.value === 'TEST_SANDBOX')

const fetchMode = async () => {
  try {
    const res = await fetch('/api/settings/mode')
    if (res.ok) mode.value = (await res.json()).mode
  } catch (e) {
    console.error("Erreur de chargement du mode:", e)
  }
}

const toggleMode = async () => {
  showMenu.value = false
  const target = isSandbox.value ? 'PRODUCTION' : 'TEST_SANDBOX'
  try {
    modeBusy.value = true
    const res = await fetch('/api/settings/mode', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ mode: target })
    })
    if (res.ok) {
      mode.value = (await res.json()).mode
      closeOverlays()
      await fetchDashboard()
      triggerNotification(isSandbox.value ? "Mode test activé : base de démonstration isolée." : "Retour en mode production.")
    } else {
      triggerNotification("Impossible de changer de mode.", "error")
    }
  } catch (e) {
    console.error(e)
    triggerNotification("Impossible de joindre le serveur.", "error")
  } finally {
    modeBusy.value = false
  }
}

// Pas de confirm() : WKWebView (app macOS) n'a pas de WKUIDelegate et le retournerait toujours false.
const resetDemo = async () => {
  showMenu.value = false
  try {
    modeBusy.value = true
    const reset = await fetch('/api/settings/sandbox/reset', { method: 'POST' })
    const seed = reset.ok ? await fetch('/api/settings/sandbox/seed', { method: 'POST' }) : null
    if (seed && seed.ok) {
      closeOverlays()
      await fetchDashboard()
      triggerNotification("Données de démonstration réinitialisées.")
    } else {
      triggerNotification("Échec de la réinitialisation de la démo.", "error")
    }
  } catch (e) {
    console.error(e)
    triggerNotification("Impossible de joindre le serveur.", "error")
  } finally {
    modeBusy.value = false
  }
}

const allTopics = computed(() => [
  ...dashboard.value.actionableTopics,
  ...dashboard.value.waitingTopics,
  ...dashboard.value.doneTopics
])

// Derived from the dashboard so the drawer stays in sync after each action
const selectedTopic = computed(() =>
  selectedTopicId.value ? allTopics.value.find(t => t.id === selectedTopicId.value) || null : null
)

const openTopic = (id) => {
  showDirectory.value = false
  selectedTopicId.value = id
}

const closeOverlays = () => {
  selectedTopicId.value = null
  showDirectory.value = false
  showMenu.value = false
}

const onKeydown = (e) => {
  if (e.key === 'Escape') closeOverlays()
}

// Le sujet recommandé par le moteur, s'il est encore à faire.
// À défaut, on montre le premier sujet à faire : il y a toujours UNE chose à l'écran.
const recommendedTopic = computed(() => {
  const id = dashboard.value.activeAdvisory?.suggestedTopicId
  return id ? dashboard.value.actionableTopics.find(t => t.id === id) || null : null
})

const focusTopic = computed(() => recommendedTopic.value || dashboard.value.actionableTopics[0] || null)

const queue = computed(() =>
  dashboard.value.actionableTopics.filter(t => t.id !== focusTopic.value?.id)
)

const fetchDashboard = async () => {
  try {
    refreshing.value = true
    const res = await fetch('/api/dashboard')
    if (res.ok) {
      dashboard.value = await res.json()
    }
  } catch (e) {
    console.error("Erreur de chargement du dashboard:", e)
  } finally {
    refreshing.value = false
  }
}

const refreshFromMenu = () => {
  showMenu.value = false
  fetchDashboard()
}

const handleSignalSubmit = async (content) => {
  try {
    loading.value = true
    const res = await fetch('/api/signals', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ content })
    })

    if (res.ok) {
      const data = await res.json()
      dashboard.value = data.dashboard
      triggerNotification(`Noté : ${data.analysis.targetTopicTitle || 'Général'}`)
    } else {
      triggerNotification("Erreur lors de l'enregistrement de la note.", "error")
    }
  } catch (e) {
    console.error("Erreur post signal:", e)
    triggerNotification("Impossible de joindre le serveur.", "error")
  } finally {
    loading.value = false
  }
}

const handleMarkDone = async (topicId) => {
  try {
    const res = await fetch(`/api/topics/${topicId}/done`, { method: 'PATCH' })
    if (res.ok) {
      await fetchDashboard()
      triggerNotification("Terminé.")
    }
  } catch (e) {
    console.error(e)
  }
}

const handleSnooze = async (topicId, days = 1) => {
  try {
    const res = await fetch(`/api/topics/${topicId}/snooze`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ days })
    })
    if (res.ok) {
      await fetchDashboard()
      triggerNotification(days === 1 ? "Reporté à demain." : `Reporté de ${days} jours.`)
    }
  } catch (e) {
    console.error(e)
  }
}

const handleReactivate = async (topicId) => {
  try {
    const res = await fetch(`/api/topics/${topicId}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ state: 'ACTIONABLE', wakeUpAt: null })
    })
    if (res.ok) {
      await fetchDashboard()
      triggerNotification("Remis dans « Ensuite ».")
    }
  } catch (e) {
    console.error(e)
  }
}

// La confirmation est faite dans le panneau de détail (voir ProjectDetailDrawer)
const handleDelete = async (topicId) => {
  try {
    const res = await fetch(`/api/topics/${topicId}`, { method: 'DELETE' })
    if (res.ok) {
      if (selectedTopicId.value === topicId) selectedTopicId.value = null
      await fetchDashboard()
      triggerNotification("Projet supprimé.")
    }
  } catch (e) {
    console.error(e)
  }
}

let notificationTimer = null
const triggerNotification = (msg, type = 'success') => {
  notification.value = { msg, type }
  clearTimeout(notificationTimer)
  notificationTimer = setTimeout(() => {
    notification.value = null
  }, 4500)
}

const closeMenu = () => { showMenu.value = false }

onMounted(() => {
  applyTheme()
  fetchMode().then(fetchDashboard)
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('click', closeMenu)
})

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('click', closeMenu)
  clearTimeout(notificationTimer)
})
</script>

<template>
  <div class="flex min-h-screen flex-col bg-app text-ink">

    <!-- En-tête : le strict nécessaire -->
    <header class="sticky top-0 z-30 border-b border-line bg-app select-none">
      <div class="mx-auto flex h-14 max-w-3xl items-center justify-between px-5">
        <h1 class="text-[16px] font-semibold">Agenda Copilot</h1>

        <nav class="window-no-drag flex items-center gap-1 text-sm">
          <button
            @click="showDirectory = true"
            class="rounded px-3 py-1.5 text-muted transition hover:bg-sunken hover:text-ink"
          >
            Projets <span class="text-faint">{{ allTopics.length }}</span>
          </button>
          <button
            @click="showRecentSignals = !showRecentSignals"
            class="rounded px-3 py-1.5 transition hover:bg-sunken hover:text-ink"
            :class="showRecentSignals ? 'text-ink font-medium' : 'text-muted'"
            :aria-pressed="showRecentSignals"
          >
            Journal <span class="text-faint">{{ dashboard.recentSignals.length }}</span>
          </button>

          <!-- Réglages rarement utilisés -->
          <div class="relative">
            <button
              @click.stop="showMenu = !showMenu"
              class="rounded p-1.5 text-muted transition hover:bg-sunken hover:text-ink"
              aria-label="Plus d'options"
              :aria-expanded="showMenu"
            >
              <MoreHorizontal class="h-5 w-5" />
            </button>

            <div
              v-if="showMenu"
              @click.stop
              class="absolute right-0 z-50 mt-1 w-56 rounded-md border border-line bg-surface py-1 text-[14px]"
            >
              <button @click="refreshFromMenu" :disabled="refreshing" class="block w-full px-4 py-2 text-left text-ink hover:bg-sunken disabled:opacity-50">
                {{ refreshing ? 'Actualisation…' : 'Actualiser' }}
              </button>
              <button @click="toggleTheme" class="block w-full px-4 py-2 text-left text-ink hover:bg-sunken">
                {{ currentTheme === 'light' ? 'Thème sombre' : 'Thème clair' }}
              </button>
              <button @click="toggleMode" :disabled="modeBusy" class="block w-full px-4 py-2 text-left text-ink hover:bg-sunken disabled:opacity-50">
                {{ isSandbox ? 'Quitter le mode test' : 'Mode test (démo)' }}
              </button>
            </div>
          </div>
        </nav>
      </div>
    </header>

    <!-- Bandeau mode test : impossible à manquer, mais hors du chemin -->
    <div v-if="isSandbox" class="border-b border-line bg-sunken">
      <div class="mx-auto flex max-w-3xl flex-wrap items-center justify-between gap-2 px-5 py-2 text-sm">
        <span class="text-ink"><strong>Mode test</strong> · base de démonstration, tes vraies données ne sont pas touchées.</span>
        <span class="flex gap-4">
          <button @click="resetDemo" :disabled="modeBusy" class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50">Réinitialiser la démo</button>
          <button @click="toggleMode" :disabled="modeBusy" class="text-muted underline underline-offset-4 hover:text-ink disabled:opacity-50">Quitter</button>
        </span>
      </div>
    </div>

    <!-- Message de retour -->
    <transition
      enter-active-class="transition ease-out duration-150"
      enter-from-class="translate-y-2 opacity-0"
      enter-to-class="translate-y-0 opacity-100"
      leave-active-class="transition ease-in duration-100"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="notification"
        role="status"
        class="fixed bottom-6 left-1/2 z-50 flex max-w-md -translate-x-1/2 items-center gap-4 rounded-md px-4 py-3 text-[14px]"
        :class="notification.type === 'error' ? 'bg-danger text-app' : 'bg-ink text-app'"
      >
        <span>{{ notification.msg }}</span>
        <button @click="notification = null" class="opacity-70 hover:opacity-100" aria-label="Fermer">
          <X class="h-4 w-4" />
        </button>
      </div>
    </transition>

    <!-- Une seule colonne, un seul ordre de lecture -->
    <main class="mx-auto w-full max-w-3xl flex-1 space-y-10 px-5 py-8">

      <!-- 1. Quoi faire maintenant -->
      <AdvisoryHero
        :topic="focusTopic"
        :advice="recommendedTopic ? dashboard.activeAdvisory?.recommendationText : null"
        :reasoning="recommendedTopic ? dashboard.activeAdvisory?.reasoning : null"
        @complete="handleMarkDone"
        @snooze="(id) => handleSnooze(id, 1)"
        @open="openTopic"
      />

      <!-- 2. Vider sa tête -->
      <BrainDumpInput :loading="loading" @submit-signal="handleSignalSubmit" />

      <!-- Journal (à la demande) -->
      <section v-if="showRecentSignals" aria-label="Journal des notes">
        <h3 class="text-[13px] font-semibold uppercase tracking-wide text-faint">Journal des notes</h3>
        <p v-if="dashboard.recentSignals.length === 0" class="mt-3 text-muted">Aucune note pour l'instant.</p>
        <ul v-else class="mt-2 max-h-72 divide-y divide-line overflow-y-auto border-y border-line">
          <li v-for="s in dashboard.recentSignals" :key="s.id" class="flex items-baseline justify-between gap-4 py-3">
            <p class="text-[15px] leading-snug text-ink">
              <span v-if="s.topicTitle" class="font-semibold">{{ s.topicTitle }}</span>
              <span v-if="s.topicTitle" class="text-faint"> · </span>{{ s.rawContent }}
            </p>
            <span class="shrink-0 text-sm text-faint">
              {{ new Date(s.createdAt).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) }}
            </span>
          </li>
        </ul>
      </section>

      <!-- 3. La suite -->
      <ActionableList
        v-if="focusTopic"
        :topics="queue"
        @complete="handleMarkDone"
        @snooze="(id) => handleSnooze(id, 1)"
        @open="openTopic"
      />

      <!-- 4. Ce qui n'est pas de mon ressort pour le moment (replié) -->
      <WaitingList
        :topics="dashboard.waitingTopics"
        @reactivate="handleReactivate"
        @open="openTopic"
      />
    </main>

    <ProjectDirectory
      :open="showDirectory"
      :topics="allTopics"
      @close="showDirectory = false"
      @select="openTopic"
    />

    <ProjectDetailDrawer
      :topic="selectedTopic"
      @close="selectedTopicId = null"
      @complete="handleMarkDone"
      @snooze="(id) => handleSnooze(id, 1)"
      @reactivate="handleReactivate"
      @delete="handleDelete"
    />
  </div>
</template>
