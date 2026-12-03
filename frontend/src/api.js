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

/**
 * Parseur incrémental de Server-Sent Events. `feed(texte)` accepte des fragments découpés n'importe où
 * (au milieu d'une ligne, entre `\r` et `\n`…) ; `onEvent({ event, data })` reçoit chaque événement complet,
 * `data` étant le JSON décodé (ou le texte brut s'il n'est pas du JSON). `end()` vide le reste du tampon.
 */
export const createSseParser = (onEvent) => {
  let buffer = ''

  const dispatch = (block) => {
    let event = 'message'
    const data = []
    for (const line of block.split('\n')) {
      if (!line || line.startsWith(':')) continue
      const i = line.indexOf(':')
      const field = i === -1 ? line : line.slice(0, i)
      let value = i === -1 ? '' : line.slice(i + 1)
      if (value.startsWith(' ')) value = value.slice(1)
      if (field === 'event') event = value
      else if (field === 'data') data.push(value)
    }
    if (!data.length) return
    const raw = data.join('\n')
    let parsed = raw
    try { parsed = JSON.parse(raw) } catch { /* texte brut conservé */ }
    onEvent({ event, data: parsed })
  }

  return {
    feed(chunk) {
      buffer += chunk
      // Un « \r » en fin de tampon peut être suivi d'un « \n » dans le fragment suivant : on l'attend.
      const held = buffer.endsWith('\r') ? '\r' : ''
      const blocks = (held ? buffer.slice(0, -1) : buffer).replace(/\r\n?/g, '\n').split('\n\n')
      buffer = blocks.pop() + held
      blocks.forEach(dispatch)
    },
    end() {
      const rest = buffer.replace(/\r\n?/g, '\n')
      buffer = ''
      if (rest.trim()) dispatch(rest)
    }
  }
}

/**
 * POST JSON puis lecture du flux SSE (un EventSource ne sait pas faire de POST).
 * `handlers` : { step, thinking, token, done, error } reçoivent chacun `data` (déjà décodé).
 * Retourne `{ done, error }` : l'événement terminal reçu (les deux à false si le flux s'est coupé sans en envoyer).
 * Lève une Error (message lisible) si la requête échoue avant le flux (réseau, 4xx/5xx).
 */
export const streamPost = async (url, body, handlers = {}, signal) => {
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify(body),
    signal
  })
  if (!res.ok) {
    let detail = ''
    try { detail = (await res.json())?.message || '' } catch { /* corps non JSON */ }
    const err = new Error(detail || `POST ${url} : ${res.status}`)
    err.status = res.status
    throw err
  }
  if (!res.body) throw new Error('Le navigateur ne permet pas de lire le flux de réponse.')

  const result = { done: false, error: false }
  const parser = createSseParser(({ event, data }) => {
    if (event === 'done') result.done = true
    if (event === 'error') result.error = true
    handlers[event]?.(data)
  })
  const reader = res.body.getReader()
  const decoder = new TextDecoder('utf-8')
  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    parser.feed(decoder.decode(value, { stream: true }))
  }
  parser.feed(decoder.decode())
  parser.end()
  return result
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
