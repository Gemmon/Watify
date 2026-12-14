import { Segmented } from '../components/ui/segmented'
import { setLights, useLights } from '../lib/lights'
import { setTheme, useTheme } from '../lib/theme'
import { Section } from './sections'

const THEME_OPTIONS = [
  { value: 'light', label: 'Light' },
  { value: 'dark', label: 'Dark' },
  { value: 'system', label: 'System' },
] as const

const LIGHT_OPTIONS = [
  { value: 'off', label: 'Off' },
  { value: 'low', label: 'Low' },
  { value: 'medium', label: 'Medium' },
  { value: 'high', label: 'High' },
] as const

/** How the app looks in this browser. It needs no account: nothing is sent to the API. */
export function Personalisation() {
  const theme = useTheme((state) => state.theme)
  const lights = useLights((state) => state.lights)
  return (
    <Section title="Personalisation">
      <Segmented legend="Theme" options={THEME_OPTIONS} value={theme} onChange={setTheme} />
      <Segmented
        legend="Lights"
        hint="The glow around the page in the colour of the cover, while a track is in the player."
        options={LIGHT_OPTIONS}
        value={lights}
        onChange={setLights}
      />
      <p className="text-sm text-muted-foreground">Saved in this browser only.</p>
    </Section>
  )
}
