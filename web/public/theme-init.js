// Sets the theme before the first paint, so a dark page never flashes light. The same rule as
// src/lib/theme.ts; a file of its own, not an inline script, so a strict CSP can allow it.
;(function () {
  var choice = null
  try {
    choice = localStorage.getItem('watify.theme')
  } catch {
    // No storage: follow the system.
  }
  var dark =
    choice === 'dark' || (choice !== 'light' && matchMedia('(prefers-color-scheme: dark)').matches)
  document.documentElement.classList.toggle('dark', dark)
})()
