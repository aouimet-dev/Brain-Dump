import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseCommand, isBusy } from '../src/api.js'

test('une commande connue est reconnue, sans tenir compte de la casse ni des espaces', () => {
  assert.deepEqual(parseCommand('/next'), { command: '/next' })
  assert.deepEqual(parseCommand('  /TEST  '), { command: '/test' })
})

test('une commande inconnue est signalée, un texte normal est un dump', () => {
  assert.deepEqual(parseCommand('/bof'), { unknown: '/bof' })
  assert.equal(parseCommand('appeler le garage'), null)
  assert.equal(parseCommand('/next\net autre chose'), null)
})

test('le pipeline est occupé tant que quelque chose est en file, en cours ou planifié', () => {
  assert.equal(isBusy({ pending: 0, processing: 0, reflecting: false, reflectionAt: null }), false)
  assert.equal(isBusy({ pending: 1, processing: 0, reflecting: false, reflectionAt: null }), true)
  assert.equal(isBusy({ pending: 0, processing: 0, reflecting: false, reflectionAt: '2026-12-03T10:00:00' }), true)
})
