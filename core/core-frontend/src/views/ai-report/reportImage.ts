// Local raster conversion. Original files, file names and metadata never leave the picker.
export interface ReportRegion {
  x: number
  y: number
  width: number
  height: number
}

export interface ReportReference {
  file: File
  width: number
  height: number
  thumbnail: string
  crop: ReportRegion
}

const limit = 1920
const gap = 14

function validateFiles(files: File[]) {
  if (
    !files.length ||
    files.length > 4 ||
    files.some(
      file =>
        !['image/jpeg', 'image/png'].includes(file.type) ||
        file.size <= 0 ||
        file.size > 10 * 1024 * 1024
    ) ||
    files.reduce((total, file) => total + file.size, 0) > 24 * 1024 * 1024
  )
    throw new Error('unsupported image')
}

function live(signal?: AbortSignal) {
  if (signal?.aborted) throw new Error('cancelled')
}

// Decode sequentially. Do not keep four full-size bitmaps alive while a user edits the crops.
async function readBitmap<T>(
  file: File,
  signal: AbortSignal | undefined,
  run: (bitmap: ImageBitmap) => T | Promise<T>
): Promise<T> {
  live(signal)
  const bitmap = await createImageBitmap(file)
  try {
    live(signal)
    if (!bitmap.width || !bitmap.height || bitmap.width * bitmap.height > 24_000_000)
      throw new Error('image exceeds pixel limit')
    return await run(bitmap)
  } finally {
    bitmap.close()
  }
}

function surface(width: number, height: number) {
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const context = canvas.getContext('2d')
  if (!context) throw new Error('image context unavailable')
  context.fillStyle = '#ffffff'
  context.fillRect(0, 0, width, height)
  return { canvas, context }
}

function encode(canvas: HTMLCanvasElement) {
  for (const quality of [0.85, 0.7, 0.55, 0.4]) {
    const image = canvas.toDataURL('image/jpeg', quality)
    if (image.startsWith('data:image/jpeg;base64,') && image.length <= 950000) return image
  }
  throw new Error('image exceeds request limit')
}

function resize(bitmap: ImageBitmap, size: number) {
  const scale = Math.min(1, size / Math.max(bitmap.width, bitmap.height))
  const width = Math.max(1, Math.floor(bitmap.width * scale))
  const height = Math.max(1, Math.floor(bitmap.height * scale))
  const { canvas, context } = surface(width, height)
  context.drawImage(bitmap, 0, 0, width, height)
  return encode(canvas)
}

export async function prepareReportImage(file: File): Promise<string> {
  validateFiles([file])
  return readBitmap(file, undefined, bitmap => resize(bitmap, limit))
}

export async function readReportReferences(files: File[], signal: AbortSignal) {
  validateFiles(files)
  const references: ReportReference[] = []
  for (const file of files) {
    const item = await readBitmap(file, signal, bitmap => ({
      file,
      width: bitmap.width,
      height: bitmap.height,
      crop: { x: 0, y: 0, width: bitmap.width, height: bitmap.height },
      thumbnail: resize(bitmap, 1024)
    }))
    references.push(item)
  }
  return references
}

export function fits(region: ReportRegion, width: number, height: number) {
  const { x, y, width: w, height: h } = region
  return (
    [x, y, w, h, width, height].every(Number.isSafeInteger) &&
    x >= 0 &&
    y >= 0 &&
    w > 0 &&
    h > 0 &&
    x + w <= width &&
    y + h <= height
  )
}

// Respect source aspect ratios, preserve the chosen order and never upscale a small screenshot.
export function referenceLayout(items: ReportReference[], columns: number) {
  if (
    !items.length ||
    items.length > 4 ||
    !Number.isInteger(columns) ||
    columns < 1 ||
    columns > items.length ||
    items.some(item => !fits(item.crop, item.width, item.height))
  )
    throw new Error('invalid reference layout')
  const rows = Math.ceil(items.length / columns)
  const maxWidth = Math.max(...items.map(item => item.crop.width))
  const maxHeight = Math.max(...items.map(item => item.crop.height))
  const scale = Math.min(
    1,
    (limit - (columns - 1) * gap) / (columns * maxWidth),
    (limit - (rows - 1) * gap) / (rows * maxHeight)
  )
  const cellWidth = Math.max(1, Math.floor(maxWidth * scale))
  const cellHeight = Math.max(1, Math.floor(maxHeight * scale))
  const panels = items.map(({ crop }, index) => {
    const width = Math.max(1, Math.floor(crop.width * scale))
    const height = Math.max(1, Math.floor(crop.height * scale))
    const x = (index % columns) * (cellWidth + gap) + Math.floor((cellWidth - width) / 2)
    const y =
      Math.floor(index / columns) * (cellHeight + gap) + Math.floor((cellHeight - height) / 2)
    return { x, y, width, height }
  })
  return {
    width: columns * cellWidth + (columns - 1) * gap,
    height: rows * cellHeight + (rows - 1) * gap,
    panels
  }
}

export async function composeReportReferences(
  items: ReportReference[],
  columns: number,
  signal: AbortSignal
) {
  const sources = items.map(item => ({ ...item, crop: { ...item.crop } }))
  validateFiles(sources.map(item => item.file))
  live(signal)
  const layout = referenceLayout(sources, columns)
  const { canvas, context } = surface(layout.width, layout.height)
  for (const [index, item] of sources.entries()) {
    const panel = layout.panels[index]
    await readBitmap(item.file, signal, async bitmap => {
      if (bitmap.width !== item.width || bitmap.height !== item.height)
        throw new Error('image dimensions changed')
      const { x, y, width, height } = item.crop
      // Isolate the requested pixels before resampling to avoid blending adjacent private text.
      const clipped =
        width === bitmap.width && height === bitmap.height
          ? bitmap
          : await createImageBitmap(bitmap, x, y, width, height)
      try {
        live(signal)
        context.drawImage(clipped, panel.x, panel.y, panel.width, panel.height)
      } finally {
        if (clipped !== bitmap) clipped.close()
      }
    })
  }
  live(signal)
  return encode(canvas)
}

// Search along all four existing edges. Demand sustained contrast across most of an edge so that
// isolated ticks or text do not pull a chart into a nearby label. A hint never mutates the plan.
export function suggestReferenceBounds(image: ImageData, region: ReportRegion): ReportRegion {
  if (!fits(region, 72, 48) || image.width < 216 || image.height < 144) return region
  const { data, width, height } = image
  const edge = (vertical: boolean, cell: number, from: number, to: number) => {
    const span = vertical ? width : height
    const step = span / (vertical ? 72 : 48)
    const cross = vertical ? height / 48 : width / 72
    const start = Math.ceil((from + 0.5) * cross)
    const end = Math.floor((to - 0.5) * cross)
    const original = Math.round(cell * step)
    if (original === 0 || original === span || start >= end) return cell
    let best = cell
    let score = 0
    const first = Math.max(1, Math.ceil(original - step * 2))
    const last = Math.min(span - 1, Math.floor(original + step * 2))
    for (let pixel = first; pixel <= last; pixel++) {
      let hits = 0
      for (let offset = start; offset < end; offset++) {
        const right = 4 * (vertical ? offset * width + pixel : pixel * width + offset)
        const left = right - 4 * (vertical ? 1 : width)
        const contrast =
          Math.abs(data[right] - data[left]) +
          Math.abs(data[right + 1] - data[left + 1]) +
          Math.abs(data[right + 2] - data[left + 2])
        if (contrast >= 45) hits++
      }
      const coverage = hits / (end - start)
      const next = coverage - Math.abs(pixel - original) / (step * 12)
      if (coverage >= 0.65 && next > score) {
        score = next
        best = Math.round(pixel / step)
      }
    }
    return best
  }
  const x2 = region.x + region.width
  const y2 = region.y + region.height
  const x = edge(true, region.x, region.y, y2)
  const y = edge(false, region.y, region.x, x2)
  const w = edge(true, x2, region.y, y2) - x
  const h = edge(false, y2, region.x, x2) - y
  const next = { x, y, width: w, height: h }
  return w >= 8 && h >= 4 && fits(next, 72, 48) ? next : region
}
