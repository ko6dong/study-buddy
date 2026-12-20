import { ref } from 'vue'
import { systemApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { Citation, SystemStatus } from '../api/types'

export const systemStatus = ref<SystemStatus | null>(null)
export const systemError = ref<ApiError | null>(null)

export async function loadSystemStatus(): Promise<void> {
  try {
    systemStatus.value = await systemApi.status()
    systemError.value = null
  } catch (e) {
    systemStatus.value = null
    systemError.value = asApiError(e)
  }
}

/** 근거 보기 창 (전역 하나) */
export const openedCitation = ref<{ citation: Citation | null; label: string } | null>(null)

export function showCitation(citation: Citation | null, label = ''): void {
  openedCitation.value = { citation, label }
}

export function closeCitation(): void {
  openedCitation.value = null
}
