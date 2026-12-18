import type { AiReportDatasetMatch } from '@/api/aiConversation'

type Page = { matches: AiReportDatasetMatch[]; revision: string }
type ReadPage = (ids: string[], revision?: string) => Promise<Page>
const order = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0)

// A partial ranking could auto-select a different dataset. Never expose intermediate pages.
export async function rankAuthorizedDatasets(
  ids: string[],
  read: ReadPage,
  current: () => boolean
): Promise<AiReportDatasetMatch[]> {
  let top: AiReportDatasetMatch[] = []
  let revision: string | undefined
  const unique = [...new Set(ids)]
  for (let start = 0; start < unique.length; start += 32) {
    if (!current()) throw new Error('scope changed')
    const page = unique.slice(start, start + 32)
    const result = await read(page, revision)
    if (
      !current() ||
      !result.revision ||
      (revision !== undefined && revision !== result.revision) ||
      result.matches.length > 5 ||
      result.matches.some(match => !page.includes(match.id) || !Number.isFinite(match.score))
    ) {
      throw new Error('invalid recommendation page')
    }
    revision = result.revision
    top = [...top, ...result.matches]
      .sort((a, b) => b.score - a.score || order(a.name, b.name) || order(a.id, b.id))
      .slice(0, 5)
  }
  return top
}
