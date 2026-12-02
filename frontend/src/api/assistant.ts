import type { AssistantRecommendations } from '../types/assistant'
import { request } from '../utils/request'

/** 通过现有鉴权请求层发送单轮资料需求，模型凭证只保存在后端。 */
export function recommendCourseResources(question: string): Promise<AssistantRecommendations> {
  return request.post<AssistantRecommendations>('/assistant/recommendations', { question })
}
