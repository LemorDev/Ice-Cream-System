import assert from 'node:assert/strict'
import test from 'node:test'
import { adminVerificationRemaining } from './admin-verification.ts'

test('administrator verification expires one hour after the server timestamp', () => {
  const verifiedAt = '2026-11-15T04:00:00Z'
  assert.equal(adminVerificationRemaining(verifiedAt, Date.parse('2026-11-15T04:59:59.999Z')), 1)
  assert.equal(adminVerificationRemaining(verifiedAt, Date.parse('2026-11-15T05:00:00Z')), 0)
  assert.equal(adminVerificationRemaining(verifiedAt, Date.parse('2026-11-15T05:20:00Z')), 0)
  assert.equal(adminVerificationRemaining(undefined), 0)
  assert.equal(adminVerificationRemaining('invalid'), 0)
})
