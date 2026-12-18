import { useTranslation } from 'react-i18next'
import { FileImage } from '../components/FileImage'
import { Button } from '../components/ui/button'
import { removeFoundCover, type TaskView } from './manager'

/**
 * The cover a file in the upload form will get (D-093): the one picked for every file, or
 * else the one found inside this file, which can be removed. Nothing means the generated one.
 */
export function RowCover({ row, picked }: { row: TaskView; picked: File | null }) {
  const { t } = useTranslation()
  const editable = !row.submitted && !row.closed
  // After the submit the row knows what was sent; the form may have moved on.
  const cover = editable && picked ? { file: picked, picked: true } : row.cover
  // Always there, so that a screen reader hears the cover appear.
  return (
    <div aria-live="polite">
      {cover && (
        <div className="mt-2 flex items-center gap-3">
          <FileImage
            file={cover.file}
            alt={t('upload.coverOf', { value: row.name })}
            className="size-16 shrink-0 rounded-lg object-cover"
          />
          <div className="min-w-0 text-sm">
            <p className="text-muted-foreground">
              {cover.picked ? t('upload.coverPicked') : t('upload.coverFoundInFile')}
            </p>
            {editable && !cover.picked && (
              <Button
                type="button"
                variant="link"
                className="py-1"
                aria-label={t('upload.removeCoverOf', { value: row.name })}
                onClick={() => {
                  removeFoundCover(row.id)
                }}
              >
                {t('trackManage.removeCover')}
              </Button>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
