import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useId, useState, type ReactNode, type SubmitEvent } from 'react'
import {
  changeEmail,
  changePassword,
  exportMe,
  startAvatarUpload,
  updateMe,
  type Me,
} from '../api/generated'
import { Field, FormError, PasswordRules } from '../components/form'
import { Button } from '../components/ui/button'
import { Label } from '../components/ui/label'
import { ME_KEY } from '../lib/me'
import { passwordIsValid } from '../lib/password'
import { problemMessage } from '../lib/problem'
import { setSession } from '../lib/session'
import { putFile } from '../upload/put'

const MAX_AVATAR_BYTES = 5 * 1024 * 1024
const AVATAR_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const

export function Section({ title, children }: { title: string; children: ReactNode }) {
  const id = useId()
  return (
    <section aria-labelledby={id} className="mt-10 border-t border-border pt-6">
      <h2 id={id} className="text-xl font-semibold">
        {title}
      </h2>
      <div className="mt-4 space-y-4">{children}</div>
    </section>
  )
}

function Done({ children }: { children: ReactNode }) {
  return (
    <p role="status" className="text-sm">
      {children}
    </p>
  )
}

/** A password-confirmed action cannot be used by a Google-only account (D-059). */
export function NeedsPassword() {
  return (
    <p className="text-sm">
      Your account has no password yet. Use{' '}
      <Link to="/forgot-password" className="text-primary underline">
        Forgot your password
      </Link>{' '}
      to set one first.
    </p>
  )
}

export function ProfileSection({ me }: { me: Me }) {
  const queryClient = useQueryClient()
  const [displayName, setDisplayName] = useState(me.display_name)
  const [bio, setBio] = useState(me.bio ?? '')
  const [avatar, setAvatar] = useState<File | null>(null)
  const [avatarError, setAvatarError] = useState<string | null>(null)
  const bioId = useId()
  const avatarId = useId()

  const save = useMutation({
    mutationFn: async () => {
      let newAvatarId: string | undefined
      if (avatar) {
        const upload = (
          await startAvatarUpload({
            body: { content_type: avatar.type as (typeof AVATAR_TYPES)[number] },
            throwOnError: true,
          })
        ).data
        await putFile(upload.upload, avatar)
        newAvatarId = upload.avatar_id
      }
      return (
        await updateMe({
          body: {
            display_name: displayName.trim(),
            bio: bio.trim() || null,
            ...(newAvatarId ? { avatar_id: newAvatarId } : {}),
          },
          throwOnError: true,
        })
      ).data
    },
    onSuccess: async () => {
      setAvatar(null)
      await queryClient.invalidateQueries({ queryKey: ME_KEY })
    },
  })
  const removeAvatar = useMutation({
    mutationFn: async () => updateMe({ body: { avatar_id: null }, throwOnError: true }),
    onSuccess: async () => queryClient.invalidateQueries({ queryKey: ME_KEY }),
  })

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    save.mutate()
  }
  const pickAvatar = (file: File | undefined) => {
    setAvatarError(null)
    if (!file) {
      setAvatar(null)
      return
    }
    if (!(AVATAR_TYPES as readonly string[]).includes(file.type)) {
      setAvatarError('Choose a JPEG, PNG or WebP image.')
      return
    }
    if (file.size > MAX_AVATAR_BYTES) {
      setAvatarError('The image is larger than 5 MB.')
      return
    }
    setAvatar(file)
  }

  return (
    <Section title="Profile">
      <form onSubmit={onSubmit} className="space-y-4" aria-label="Profile">
        <Field
          label="Display name"
          required
          maxLength={50}
          value={displayName}
          onChange={(event) => {
            setDisplayName(event.target.value)
          }}
        />
        <div>
          <Label htmlFor={bioId}>Bio</Label>
          <textarea
            id={bioId}
            value={bio}
            maxLength={500}
            rows={3}
            onChange={(event) => {
              setBio(event.target.value)
            }}
            className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
          />
        </div>
        <div>
          <Label htmlFor={avatarId}>Avatar (JPEG, PNG or WebP, up to 5 MB)</Label>
          {me.avatar_url && (
            <img
              src={me.avatar_url}
              alt="Your current avatar"
              className="mb-2 size-16 rounded-full"
            />
          )}
          <input
            id={avatarId}
            type="file"
            accept={AVATAR_TYPES.join(',')}
            onChange={(event) => {
              pickAvatar(event.target.files?.[0])
            }}
            className="block text-sm"
          />
          {avatarError && (
            <p role="alert" className="mt-1 text-sm text-danger">
              {avatarError}
            </p>
          )}
          {me.avatar_url && (
            <Button
              type="button"
              variant="link"
              className="mt-1 h-auto py-0"
              disabled={removeAvatar.isPending}
              onClick={() => {
                removeAvatar.mutate()
              }}
            >
              Remove avatar
            </Button>
          )}
        </div>
        <FormError
          message={
            save.isError
              ? problemMessage(save.error)
              : removeAvatar.isError
                ? problemMessage(removeAvatar.error)
                : null
          }
        />
        {save.isSuccess && <Done>Profile saved.</Done>}
        <Button type="submit" disabled={save.isPending || !displayName.trim()}>
          {save.isPending ? 'Saving…' : 'Save profile'}
        </Button>
      </form>
    </Section>
  )
}

export function EmailSection({ me }: { me: Me }) {
  const [newEmail, setNewEmail] = useState('')
  const [password, setPassword] = useState('')
  const change = useMutation({
    mutationFn: async () =>
      changeEmail({ body: { new_email: newEmail.trim(), password }, throwOnError: true }),
    onSuccess: () => {
      setPassword('')
    },
  })
  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    change.mutate()
  }
  return (
    <Section title="Email address">
      <p className="text-sm">
        Your address is <strong>{me.email}</strong>.
      </p>
      {me.has_password ? (
        <form onSubmit={onSubmit} className="space-y-4" aria-label="Change email">
          <Field
            label="New email address"
            type="email"
            autoComplete="email"
            required
            value={newEmail}
            onChange={(event) => {
              setNewEmail(event.target.value)
            }}
          />
          <Field
            label="Password to confirm the change"
            type="password"
            autoComplete="current-password"
            required
            value={password}
            onChange={(event) => {
              setPassword(event.target.value)
            }}
          />
          <FormError message={change.isError ? problemMessage(change.error) : null} />
          {change.isSuccess && (
            <Done>
              If the address can be used, we sent a link to it. Your address changes when you open
              that link.
            </Done>
          )}
          <Button type="submit" disabled={change.isPending}>
            {change.isPending ? 'Sending…' : 'Change email'}
          </Button>
        </form>
      ) : (
        <NeedsPassword />
      )}
    </Section>
  )
}

export function PasswordSection({ me }: { me: Me }) {
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const change = useMutation({
    mutationFn: async () =>
      (
        await changePassword({
          body: { current_password: current, new_password: next },
          throwOnError: true,
        })
      ).data,
    onSuccess: (tokens) => {
      // Every other session is signed out (D-059); this one continues on the new tokens.
      setSession(tokens.access_token, tokens.expires_in)
      setCurrent('')
      setNext('')
    },
  })
  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    change.mutate()
  }
  return (
    <Section title="Password">
      {me.has_password ? (
        <form onSubmit={onSubmit} className="space-y-4" aria-label="Change password">
          <Field
            label="Current password"
            type="password"
            autoComplete="current-password"
            required
            value={current}
            onChange={(event) => {
              setCurrent(event.target.value)
            }}
          />
          <Field
            label="New password"
            type="password"
            autoComplete="new-password"
            required
            value={next}
            hint={<PasswordRules password={next} />}
            onChange={(event) => {
              setNext(event.target.value)
            }}
          />
          <FormError message={change.isError ? problemMessage(change.error) : null} />
          {change.isSuccess && (
            <Done>Password changed. You were signed out of your other devices.</Done>
          )}
          <Button type="submit" disabled={change.isPending || !passwordIsValid(next) || !current}>
            {change.isPending ? 'Saving…' : 'Change password'}
          </Button>
        </form>
      ) : (
        <NeedsPassword />
      )}
    </Section>
  )
}

export function ExportSection() {
  const download = useMutation({
    mutationFn: async () => {
      const data = (await exportMe({ throwOnError: true })).data
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = 'watify-export.json'
      document.body.append(link)
      link.click()
      link.remove()
      URL.revokeObjectURL(url)
    },
  })
  return (
    <Section title="Your data">
      <p className="text-sm">
        Download your profile, tracks, playlists, comments, likes, follows and listening history as
        one JSON file. Audio files are not included.
      </p>
      <FormError message={download.isError ? problemMessage(download.error) : null} />
      {download.isSuccess && <Done>Your export was downloaded.</Done>}
      <Button
        type="button"
        variant="outline"
        disabled={download.isPending}
        onClick={() => {
          download.mutate()
        }}
      >
        {download.isPending ? 'Preparing…' : 'Download my data'}
      </Button>
    </Section>
  )
}
