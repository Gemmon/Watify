/** Upload limits (D-017), apart from validate.ts so the preparation worker loads no i18n. */
export const MAX_AUDIO_BYTES = 200 * 1024 * 1024
export const MAX_AUDIO_SECONDS = 20 * 60
export const MAX_COVER_BYTES = 10 * 1024 * 1024
export const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const
