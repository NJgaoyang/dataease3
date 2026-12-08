import { PluginLoadError } from './loader'

// The independent community runtime does not load or execute remote extension scripts.
export const loadPluginComponent = async (jsname: unknown): Promise<unknown> => {
  throw new PluginLoadError(
    'UNAVAILABLE',
    `Community plugin loading is disabled: ${String(jsname)}`
  )
}
