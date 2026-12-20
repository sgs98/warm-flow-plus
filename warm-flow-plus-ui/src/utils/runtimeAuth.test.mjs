import assert from 'node:assert/strict'
import test from 'node:test'
import {
  getRuntimeAuth,
  hasRuntimeAuth,
  onRuntimeAuthChange,
  setRuntimeAuth
} from './runtimeAuth.js'

test('notifies subscribers when parent supplies auth headers', () => {
  let calls = 0
  const dispose = onRuntimeAuthChange(() => { calls += 1 })

  setRuntimeAuth({ Authorization: 'Bearer token', invalid: 1 })
  assert.equal(calls, 1)
  assert.deepEqual(getRuntimeAuth(), { Authorization: 'Bearer token' })
  assert.equal(hasRuntimeAuth(), true)

  dispose()
  setRuntimeAuth({ Authorization: 'Bearer next' })
  assert.equal(calls, 1)
})

test('clearing auth headers does not notify subscribers', () => {
  let calls = 0
  const dispose = onRuntimeAuthChange(() => { calls += 1 })

  setRuntimeAuth({})
  assert.equal(calls, 0)
  assert.equal(hasRuntimeAuth(), false)

  dispose()
})
