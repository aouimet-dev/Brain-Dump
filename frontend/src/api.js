// Petit client REST : lève une erreur lisible (avec le statut HTTP) si le serveur répond en erreur.
const request = async (method, url, body) => {
  const res = await fetch(url, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  if (!res.ok) {
    let detail = ''
    try { const body = await res.json(); detail = body?.detail || body?.message || '' } catch { /* corps non JSON */ }
    const err = new Error(detail || `${method} ${url} : ${res.status}`)
    err.status = res.status
    throw err
  }
  return res.status === 204 || res.headers.get('content-length') === '0' ? null : res.json()
}

export const api = {
  get: (url) => request('GET', url),
  post: (url, body) => request('POST', url, body ?? {}),
  put: (url, body) => request('PUT', url, body),
  patch: (url, body) => request('PATCH', url, body ?? {}),
  del: (url) => request('DELETE', url)
}

/** Commandes tapées dans la zone de dump : jamais envoyées au modèle. */
export const COMMANDS = [
  { name: '/next', help: 'Réfléchir maintenant à ma prochaine tâche' },
  { name: '/test', help: 'Entrer en mode test (copie de ta base) ou en sortir' },
  { name: '/reset', help: 'Mode test : refaire la copie de ta vraie base' },
  { name: '/aide', help: 'Liste des commandes' }
]

/** « /next » → { command: '/next' } ; « /inconnue » → { unknown: '/inconnue' } ; texte normal → null. */
export const parseCommand = (text) => {
  const t = text.trim()
  if (!t.startsWith('/') || t.includes('\n')) return null
  const name = t.split(/\s+/)[0].toLowerCase()
  return COMMANDS.some(c => c.name === name) ? { command: name } : { unknown: name }
}

/** Le pipeline travaille encore : le tableau de bord est rafraîchi souvent. */
export const isBusy = (status) => !!status && (status.pending > 0 || status.processing > 0 || status.reflecting || !!status.reflectionAt)

const DAY = new Intl.DateTimeFormat('fr-CA', { weekday: 'short', day: 'numeric', month: 'short' })

/** « Aujourd'hui », « Demain », « Hier » ou « jeu. 10 déc. » */
export const dayLabel = (value) => {
  if (!value) return ''
  const date = new Date(value.length === 10 ? `${value}T00:00:00` : value)
  const today = new Date(); today.setHours(0, 0, 0, 0)
  const d = new Date(date); d.setHours(0, 0, 0, 0)
  const diff = Math.round((d - today) / 86400000)
  if (diff === 0) return "Aujourd'hui"
  if (diff === 1) return 'Demain'
  if (diff === -1) return 'Hier'
  return DAY.format(date)
}

export const time = (iso) => iso ? new Date(iso).toLocaleTimeString('fr-CA', { hour: '2-digit', minute: '2-digit' }) : ''
