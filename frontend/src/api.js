// Petit client REST : lève une erreur lisible si le serveur répond en erreur.
const request = async (method, url, body) => {
  const res = await fetch(url, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  if (!res.ok) throw new Error(`${method} ${url} : ${res.status}`)
  return res.status === 204 ? null : res.json()
}

export const api = {
  get: (url) => request('GET', url),
  post: (url, body) => request('POST', url, body ?? {}),
  put: (url, body) => request('PUT', url, body),
  patch: (url, body) => request('PATCH', url, body ?? {}),
  del: (url) => request('DELETE', url)
}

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

export const effortLabel = { QUICK_WIN: 'Rapide · ~15 min', DEEP_WORK: 'Travail de fond' }
