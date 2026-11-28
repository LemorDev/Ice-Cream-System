const storageKey = 'ice-cream-ims-password-attempts'
const limit = 5
const minute = 60_000
const windowMs = 15 * minute

type Attempts = { count: number; until: number }

export function createPasswordAttemptTracker(getStorage: () => Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>) {
  let inMemory: Attempts | null = null
  let storageUnavailable = false

  function read(now: number): Attempts | null {
    if (!storageUnavailable) {
      try {
        const value: Partial<Attempts> | null = JSON.parse(getStorage().getItem(storageKey) ?? 'null')
        const count = value?.count
        const until = value?.until
        inMemory = typeof count === 'number' && Number.isSafeInteger(count) && count > 0 && count <= limit &&
          typeof until === 'number' && Number.isSafeInteger(until) ? { count, until } : null
      } catch {
        storageUnavailable = true
      }
    }
    return inMemory && inMemory.until > now ? inMemory : null
  }

  function save(value: Attempts | null) {
    inMemory = value
    if (storageUnavailable) return
    try {
      if (value) getStorage().setItem(storageKey, JSON.stringify(value))
      else getStorage().removeItem(storageKey)
    } catch {
      storageUnavailable = true
    }
  }

  function cooldownMessage(until: number, now: number) {
    const minutes = Math.ceil((until - now) / minute)
    return `0 attempts left on this browser. Try again in ${minutes} ${minutes === 1 ? 'minute' : 'minutes'}.`
  }

  return {
    check(now = Date.now()) {
      const attempts = read(now)
      if (attempts?.count === limit) throw new Error(cooldownMessage(attempts.until, now))
    },
    reject(now = Date.now()): Error {
      const previous = read(now)
      if (previous?.count === limit) return new Error(cooldownMessage(previous.until, now))
      const count = (previous?.count ?? 0) + 1
      const until = count === limit ? now + windowMs : (previous?.until ?? now + windowMs)
      save({ count, until })
      const remaining = limit - count
      return new Error(remaining === 0
        ? cooldownMessage(until, now)
        : `Check your email or username and password. ${remaining} ${remaining === 1 ? 'attempt' : 'attempts'} left on this browser.`)
    },
    clear() {
      save(null)
    },
  }
}

export const passwordAttempts = createPasswordAttemptTracker(() => localStorage)
