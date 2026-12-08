import { fetchMaterial, materialContext } from '@/api/material'
import { fetchResourceImage } from '@/api/staticResource'

// A lazy boundary keeps Axios/store/router initialization out of image utility evaluation.
export const loadMaterialImage = (id: string, signal: AbortSignal) =>
  fetchMaterial(id, materialContext(), signal)

export const loadStaticImage = (path: string, signal: AbortSignal) =>
  fetchResourceImage(path, signal)
