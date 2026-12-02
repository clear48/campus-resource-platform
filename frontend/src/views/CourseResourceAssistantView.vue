<script setup lang="ts">
import { computed, ref } from 'vue'
import { recommendCourseResources } from '../api/assistant'
import type { AssistantRecommendationStatus, AssistantRecommendations } from '../types/assistant'
import { ApiBusinessError } from '../utils/request'

const MAX_QUESTION_LENGTH = 240
const question = ref('')
const submitting = ref(false)
const response = ref<AssistantRecommendations | null>(null)
const failure = ref<'auth' | 'request' | null>(null)

const statusMessages: Record<AssistantRecommendationStatus, string> = {
  MATCHED: '',
  NO_MATCH: '没有找到匹配的资料。可以换个关键词，或使用普通搜索。',
  NEEDS_CLARIFICATION: '请补充课程名或知识点，再试一次。',
  UNAVAILABLE: '助手暂时不可用，请使用普通搜索。',
}

const canSubmit = computed(() => !submitting.value
  && question.value.trim().length > 0 && question.value.length <= MAX_QUESTION_LENGTH)
const feedback = computed(() => {
  if (failure.value === 'auth') return '登录已失效，请重新登录后继续。'
  if (failure.value === 'request') return '请求失败。请重试或使用普通搜索。'
  return response.value ? statusMessages[response.value.status] : ''
})

/** 提交期间锁定输入与按钮，避免重复调用和结果关联到新问句。 */
async function submitQuestion() {
  if (!canSubmit.value) return

  submitting.value = true
  response.value = null
  failure.value = null
  try {
    response.value = await recommendCourseResources(question.value.trim())
  } catch (error) {
    // 请求层已尝试刷新会话，仍有认证错误时提供登录回跳。
    const authFailed = error instanceof ApiBusinessError && error.code >= 40101 && error.code <= 40105
    failure.value = authFailed ? 'auth' : 'request'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="assistant-view" aria-labelledby="assistant-heading">
    <el-card shadow="never" class="assistant-view__panel">
      <h1 id="assistant-heading">课程资料助手</h1>

      <form class="assistant-view__form" @submit.prevent="submitQuestion">
        <label for="assistant-question">想找什么资料？</label>
        <textarea
          id="assistant-question"
          v-model="question"
          rows="3"
          :maxlength="MAX_QUESTION_LENGTH"
          :disabled="submitting"
          placeholder="例如：想复习数据库索引，有相关笔记吗？"
          aria-describedby="assistant-question-note"
        />
        <p id="assistant-question-note" class="assistant-view__note">
          问句会发送给模型服务，请勿填写个人信息。推荐依据为平台公开资料信息。
        </p>
        <div class="assistant-view__actions">
          <button
            type="submit"
            class="portal-button assistant-view__submit"
            :disabled="!canSubmit"
          >
            {{ submitting ? '正在查询…' : '查找资料' }}
          </button>
          <RouterLink v-if="failure === 'auth'" :to="{ name: 'login', query: { redirect: '/assistant' } }">
            重新登录
          </RouterLink>
          <RouterLink :to="{ name: 'search' }">普通搜索</RouterLink>
        </div>
      </form>
    </el-card>

    <div aria-live="polite" :aria-busy="submitting">
      <p v-if="feedback" class="assistant-view__feedback">{{ feedback }}</p>
      <section v-if="response?.status === 'MATCHED'" class="assistant-view__results" aria-labelledby="assistant-results">
        <h2 id="assistant-results">推荐资料</h2>
        <ul>
          <li v-for="item in response.recommendations" :key="item.resourceId">
            <RouterLink :to="{ name: 'resource-detail', params: { resourceId: item.resourceId } }">
              {{ item.title }}
            </RouterLink>
            <p class="assistant-view__course">{{ item.courseName }}</p>
            <p>{{ item.reason }}</p>
          </li>
        </ul>
      </section>
    </div>
  </section>
</template>

<style scoped>
.assistant-view {
  width: min(780px, 100%);
  overflow-wrap: anywhere;
}

.assistant-view__panel {
  background: var(--portal-surface);
}

.assistant-view__panel h1 {
  margin: 0 0 24px;
  font-size: clamp(26px, 4vw, 36px);
}

.assistant-view__form label {
  display: block;
  margin-bottom: 8px;
  font-weight: 700;
}

.assistant-view__form textarea {
  box-sizing: border-box;
  display: block;
  width: 100%;
  padding: 12px;
  color: var(--portal-ink);
  font: inherit;
  line-height: 1.5;
  resize: vertical;
  background: #fff;
  border: 1px solid var(--portal-line);
  border-radius: var(--portal-radius-sm);
}

.assistant-view__form textarea:focus-visible {
  outline: 2px solid var(--portal-primary);
  outline-offset: 2px;
}

.assistant-view__note,
.assistant-view__course {
  color: var(--portal-muted);
  font-size: 14px;
}

.assistant-view__note {
  margin: 10px 0 18px;
}

.assistant-view__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
}

.assistant-view__actions a,
.assistant-view__results a {
  color: var(--portal-primary-dark);
  text-underline-offset: 3px;
}

.assistant-view__submit {
  color: #fff;
  cursor: pointer;
  background: var(--portal-primary);
  border: 0;
}

.assistant-view__submit:disabled {
  cursor: not-allowed;
  opacity: 0.55;
  transform: none;
}

.assistant-view__feedback {
  padding: 14px 18px;
  background: var(--portal-primary-soft);
  border-radius: var(--portal-radius-sm);
}

.assistant-view__results {
  margin-top: 24px;
}

.assistant-view__results h2 {
  font-size: 20px;
}

.assistant-view__results ul {
  display: grid;
  gap: 12px;
  padding: 0;
  list-style: none;
}

.assistant-view__results li {
  padding: 16px;
  background: var(--portal-surface);
  border: 1px solid var(--portal-line);
  border-radius: var(--portal-radius-sm);
}

.assistant-view__results a {
  font-weight: 700;
}

.assistant-view__results li p {
  margin: 6px 0 0;
}
</style>
