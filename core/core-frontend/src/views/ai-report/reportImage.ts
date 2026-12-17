// Bounded local raster conversion. No file name, EXIF, URL or original bytes are submitted.
export async function prepareReportImage(file: File): Promise<string> {
  if (!['image/jpeg', 'image/png'].includes(file.type) || file.size > 10 * 1024 * 1024)
    throw new Error('unsupported image')
  const bitmap = await createImageBitmap(file)
  try {
    if (!bitmap.width || !bitmap.height || bitmap.width * bitmap.height > 24_000_000)
      throw new Error('image exceeds pixel limit')
    const scale = Math.min(1, 1920 / Math.max(bitmap.width, bitmap.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.floor(bitmap.width * scale))
    canvas.height = Math.max(1, Math.floor(bitmap.height * scale))
    const context = canvas.getContext('2d')
    if (!context) throw new Error('image context unavailable')
    context.fillStyle = '#ffffff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    for (const quality of [0.85, 0.7, 0.55, 0.4]) {
      const image = canvas.toDataURL('image/jpeg', quality)
      if (image.startsWith('data:image/jpeg;base64,') && image.length <= 950000) return image
    }
    throw new Error('image exceeds request limit')
  } finally {
    bitmap.close()
  }
}
