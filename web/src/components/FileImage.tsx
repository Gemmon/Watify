import { useCallback } from 'react'

/** A picture from a local file. Its address lives as long as the element. */
export function FileImage({
  file,
  alt,
  className,
}: {
  file: Blob
  alt: string
  className?: string
}) {
  const show = useCallback(
    (image: HTMLImageElement | null) => {
      if (!image) return
      const url = URL.createObjectURL(file)
      image.src = url
      return () => {
        URL.revokeObjectURL(url)
      }
    },
    [file],
  )
  return <img ref={show} alt={alt} className={className} />
}
