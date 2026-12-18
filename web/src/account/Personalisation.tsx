import { useTranslation } from 'react-i18next'
import { Segmented } from '../components/ui/segmented'
import { setLights, setWave, useLights } from '../lib/lights'
import { setTheme, useTheme } from '../lib/theme'
import { Section } from './sections'

const THEME_OPTIONS = [
  { value: 'light', label: 'personalisation.light' },
  { value: 'dark', label: 'personalisation.dark' },
  { value: 'system', label: 'personalisation.system' },
] as const

const LIGHT_OPTIONS = [
  { value: 'off', label: 'personalisation.off' },
  { value: 'low', label: 'personalisation.low' },
  { value: 'medium', label: 'personalisation.medium' },
  { value: 'high', label: 'personalisation.high' },
] as const

const WAVE_OPTIONS = [
  { value: 'off', label: 'personalisation.off' },
  { value: 'on', label: 'personalisation.on' },
] as const

/** How the app looks in this browser. It needs no account: nothing is sent to the API. */
export function Personalisation() {
  const { t } = useTranslation()
  const theme = useTheme((state) => state.theme)
  const lights = useLights((state) => state.lights)
  const wave = useLights((state) => state.wave)
  return (
    <Section title={t('personalisation.personalisation')}>
      <Segmented
        legend={t('personalisation.theme')}
        options={THEME_OPTIONS.map(({ value, label }) => ({ value, label: t(label) }))}
        value={theme}
        onChange={setTheme}
      />
      <Segmented
        legend={t('personalisation.lights')}
        hint={t('personalisation.lightsDescription')}
        options={LIGHT_OPTIONS.map(({ value, label }) => ({ value, label: t(label) }))}
        value={lights}
        onChange={setLights}
      />
      <Segmented
        legend={t('personalisation.wavingPlayer')}
        hint={t('personalisation.waveDescription')}
        options={WAVE_OPTIONS.map(({ value, label }) => ({ value, label: t(label) }))}
        value={wave ? 'on' : 'off'}
        onChange={(value) => {
          setWave(value === 'on')
        }}
      />
      <p className="text-sm text-muted-foreground">{t('personalisation.savedInThisBrowserOnly')}</p>
    </Section>
  )
}
