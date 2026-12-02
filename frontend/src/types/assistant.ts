/** 后端用状态区分推荐结果和需要回退的情况。 */
export type AssistantRecommendationStatus = 'MATCHED' | 'NO_MATCH' | 'NEEDS_CLARIFICATION' | 'UNAVAILABLE'

export interface AssistantRecommendation {
  resourceId: number
  title: string
  courseName: string
  reason: string
}

export interface AssistantRecommendations {
  status: AssistantRecommendationStatus
  recommendations: AssistantRecommendation[]
}
