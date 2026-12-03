// Tests du lecteur SSE (node --test) : aucun framework de test frontend dans le projet.
import test from 'node:test'
import assert from 'node:assert/strict'
import { createSseParser, streamPost } from '../src/api.js'

const collect = () => {
  const events = []
  return { events, parser: createSseParser(e => events.push(e)) }
}

const wire =
  'event: step\ndata: {"text":"Je cherche les projets…"}\n\n' +
  'event: thinking\ndata: {"text":"Hmm"}\n\n' +
  'event: token\ndata: {"text":"Salut é"}\n\n' +
  'event: done\ndata: {"messages":[],"dashboard":{}}\n\n'

test('événements nommés avec JSON décodé', () => {
  const { events, parser } = collect()
  parser.feed(wire)
  assert.deepEqual(events.map(e => e.event), ['step', 'thinking', 'token', 'done'])
  assert.deepEqual(events[0].data, { text: 'Je cherche les projets…' })
  assert.deepEqual(events[3].data, { messages: [], dashboard: {} })
})

test('même résultat quel que soit le découpage en fragments (1 caractère à la fois)', () => {
  const whole = collect()
  whole.parser.feed(wire)
  const split = collect()
  for (const ch of wire) split.parser.feed(ch)
  assert.deepEqual(split.events, whole.events)
})

test('fins de ligne CRLF et CR coupées entre deux fragments', () => {
  const { events, parser } = collect()
  parser.feed('event: token\r\ndata: {"text":"a"}\r')
  parser.feed('\n\r')
  parser.feed('\nevent: token\rdata: {"text":"b"}\r\r')
  parser.end() // un « \r » final attend peut-être un « \n » : la fin du flux le tranche
  assert.deepEqual(events.map(e => e.data.text), ['a', 'b'])
})

test('commentaires, champs inconnus, lignes data multiples, événement par défaut', () => {
  const { events, parser } = collect()
  parser.feed(': heartbeat\n\nid: 7\ndata: ligne1\ndata: ligne2\n\nevent: x\n\n')
  assert.deepEqual(events, [{ event: 'message', data: 'ligne1\nligne2' }])
})

test('end() vide un événement final sans ligne vide', () => {
  const { events, parser } = collect()
  parser.feed('event: done\ndata: {"ok":true}')
  assert.equal(events.length, 0)
  parser.end()
  assert.deepEqual(events, [{ event: 'done', data: { ok: true } }])
})

const streamResponse = (bytes, sizes) => {
  let pos = 0
  let i = 0
  return new Response(new ReadableStream({
    pull(controller) {
      if (pos >= bytes.length) return controller.close()
      const size = sizes[i++ % sizes.length]
      controller.enqueue(bytes.slice(pos, pos + size))
      pos += size
    }
  }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
}

test('streamPost : octets UTF-8 multi-octets coupés au milieu d\'un caractère', async () => {
  const bytes = new TextEncoder().encode(wire + 'event: token\ndata: {"text":"日本語 🙂"}\n\n')
  const original = globalThis.fetch
  let request
  globalThis.fetch = async (url, init) => { request = { url, init }; return streamResponse(bytes, [1, 2, 3, 5]) }
  try {
    const seen = []
    const result = await streamPost('/api/assistant/messages/stream', { content: 'x' }, {
      step: d => seen.push(['step', d.text]),
      thinking: d => seen.push(['thinking', d.text]),
      token: d => seen.push(['token', d.text]),
      done: () => seen.push(['done'])
    })
    assert.deepEqual(result, { done: true, error: false })
    assert.deepEqual(seen, [
      ['step', 'Je cherche les projets…'], ['thinking', 'Hmm'], ['token', 'Salut é'], ['done'], ['token', '日本語 🙂']
    ])
    assert.equal(request.init.method, 'POST')
    assert.equal(request.init.headers.Accept, 'text/event-stream')
    assert.equal(request.init.body, '{"content":"x"}')
  } finally {
    globalThis.fetch = original
  }
})

test('streamPost : flux coupé sans done → done=false ; erreur HTTP → Error avec status', async () => {
  const original = globalThis.fetch
  try {
    globalThis.fetch = async () => streamResponse(new TextEncoder().encode('event: token\ndata: {"text":"a"}\n\n'), [4])
    assert.deepEqual(await streamPost('/s', {}, {}), { done: false, error: false })

    globalThis.fetch = async () => new Response('{"message":"vide"}', { status: 400, headers: { 'Content-Type': 'application/json' } })
    await assert.rejects(streamPost('/s', {}, {}), e => e.status === 400 && e.message === 'vide')
  } finally {
    globalThis.fetch = original
  }
})
