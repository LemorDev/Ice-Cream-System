import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createPasswordAttemptTracker } from './password-attempts.ts'

function storage() {
  const values = new Map<string, string>()
  return {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => { values.set(key, value) },
    removeItem: (key: string) => { values.delete(key) },
  }
}

test('password feedback counts down through a reload and starts a full cooldown at the fifth failure', () => {
  const sharedStorage = storage()
  const firstTab = createPasswordAttemptTracker(() => sharedStorage)
  const start = 1_000
  assert.match(firstTab.reject(start).message, /4 attempts left on this browser/)
  assert.match(firstTab.reject(start + 60_000).message, /3 attempts left/)

  const secondTab = createPasswordAttemptTracker(() => sharedStorage)
  assert.match(secondTab.reject(start + 200_000).message, /2 attempts left/)
  assert.match(secondTab.reject(start + 300_000).message, /1 attempt left/)

  const fifthFailure = start + 899_999
  assert.match(secondTab.reject(fifthFailure).message, /0 attempts left.*15 minutes/)
  assert.throws(() => firstTab.check(fifthFailure + 1), /0 attempts left.*15 minutes/)
  assert.match(firstTab.reject(fifthFailure + 898_999).message, /0 attempts left.*1 minute\./)
  assert.throws(() => secondTab.check(fifthFailure + 899_999), /1 minute\./)
  assert.doesNotThrow(() => secondTab.check(fifthFailure + 900_000))
  assert.match(secondTab.reject(fifthFailure + 900_000).message, /4 attempts left/)
})

test('a successful login clears the saved browser attempts', () => {
  const sharedStorage = storage()
  const tracker = createPasswordAttemptTracker(() => sharedStorage)
  tracker.reject(1_000)
  tracker.reject(2_000)
  tracker.clear()
  const afterReload = createPasswordAttemptTracker(() => sharedStorage)
  assert.match(afterReload.reject(3_000).message, /4 attempts left/)
})

test('attempt feedback works for a browser with local storage turned off', () => {
  const tracker = createPasswordAttemptTracker(() => { throw new Error('Local storage unavailable') })
  assert.match(tracker.reject(1_000).message, /4 attempts left/)
  assert.match(tracker.reject(2_000).message, /3 attempts left/)
  tracker.clear()
  assert.match(tracker.reject(3_000).message, /4 attempts left/)
})
