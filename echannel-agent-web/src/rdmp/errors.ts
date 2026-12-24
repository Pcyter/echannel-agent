import { ApiError } from '../api/http'
import { errorText } from './store'

/** 统一错误文案：业务码走字典翻译，其余取 Error message；所有视图共用这一处。 */
export function errText(err: unknown): string {
  if (err instanceof ApiError) return errorText(err.code, err.message)
  return err instanceof Error ? err.message : String(err)
}
