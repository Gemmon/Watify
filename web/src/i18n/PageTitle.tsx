import { useMatches, useParams } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'

const titles: Record<string, string> = {
  '/account-deletion': 'accountDeletion.deleteYourWatifyAccount',
  '/admin/moderation': 'adminModeration.moderation',
  '/admin/users/': 'adminUsersIndex.userDirectory',
  '/admin/users/$userId': 'adminModeration.manageUser',
  '/browse': 'browse.browse',
  '/check-email': 'checkEmail.checkYourEmail',
  '/confirm-email-change': 'confirmEmailChange.confirmYourNewEmail',
  '/download': 'download.pageTitle',
  '/forgot-password': 'common.forgotYourPassword',
  '/history': 'history.listeningHistory',
  '/library': 'library.library',
  '/likes': 'likes.likedTracks',
  '/login': 'common.logIn',
  '/playlists/$playlistId': 'trackActions.playlist',
  '/register': 'register.createAnAccount',
  '/legal/licenses': 'footer.licenses',
  '/reset-password': 'resetPassword.chooseANewPassword',
  '/search': 'common.search',
  '/settings': 'common.settings',
  '/tracks/$trackId': 'moderation.track',
  '/upload': 'upload.uploadATrack',
  '/uploads': 'uploads.myUploads',
  '/users/$userId': 'moderation.profile',
  '/verify-email': 'verifyEmail.confirmYourEmail',
}
const legalTitles = {
  terms: 'footer.terms',
  privacy: 'footer.privacy',
  copyright: 'footer.copyright',
} as const

export function PageTitle() {
  const { t } = useTranslation()
  const routeId = useMatches({ select: (matches) => matches.at(-1)?.routeId })
  const { doc } = useParams({ strict: false })
  const key =
    routeId === '/legal/$doc' && doc && Object.hasOwn(legalTitles, doc)
      ? legalTitles[doc as keyof typeof legalTitles]
      : titles[routeId ?? '']
  return <title>{key ? t('layout.pageTitle', { page: t(key) }) : 'Watify'}</title>
}
