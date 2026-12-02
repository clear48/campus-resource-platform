import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiBusinessError } from '../utils/request'
import CourseResourceAssistantView from './CourseResourceAssistantView.vue'

const { recommendCourseResources } = vi.hoisted(() => ({ recommendCourseResources: vi.fn() }))

vi.mock('../api/assistant', () => ({ recommendCourseResources }))

let wrapper: Awaited<ReturnType<typeof mountAssistant>>

async function mountAssistant() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/assistant', name: 'assistant', component: CourseResourceAssistantView },
      { path: '/login', name: 'login', component: { template: '<div>登录</div>' } },
      { path: '/search', name: 'search', component: { template: '<div>普通搜索</div>' } },
      { path: '/resources/:resourceId', name: 'resource-detail', component: { template: '<div>资料详情</div>' } },
    ],
  })
  await router.push('/assistant')
  await router.isReady()
  return mount(CourseResourceAssistantView, { global: { plugins: [ElementPlus, router] } })
}

async function submitQuestion(question = '想找数据库索引的笔记') {
  await wrapper.get('textarea#assistant-question').setValue(question)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('CourseResourceAssistantView', () => {
  beforeEach(async () => {
    recommendCourseResources.mockReset()
    wrapper = await mountAssistant()
  })

  afterEach(() => wrapper.unmount())

  it('应修剪问句并显示推荐依据和真实资料详情链接', async () => {
    recommendCourseResources.mockResolvedValue({
      status: 'MATCHED',
      recommendations: [{ resourceId: 42, title: '数据库索引笔记', courseName: '数据库原理', reason: '资料信息匹配关键词「索引」。' }],
    })

    await submitQuestion('  想找数据库索引的笔记  ')

    expect(recommendCourseResources).toHaveBeenCalledWith('想找数据库索引的笔记')
    expect(wrapper.get('a[href="/resources/42"]').text()).toContain('数据库索引笔记')
    expect(wrapper.text()).toContain('资料信息匹配关键词「索引」。')
    expect(wrapper.get('textarea').attributes('maxlength')).toBe('240')
  })

  it.each([
    ['NO_MATCH', '没有找到匹配'],
    ['NEEDS_CLARIFICATION', '补充课程名或知识点'],
    ['UNAVAILABLE', '助手暂时不可用'],
  ])('助手返回 %s 时应显示对应提示并提供普通搜索', async (status, message) => {
    recommendCourseResources.mockResolvedValue({ status, recommendations: [] })

    await submitQuestion()

    expect(wrapper.text()).toContain(message)
    // 只返回普通搜索入口，原问句无需进入搜索 URL 或公开热词。
    expect(wrapper.get('a[href="/search"]').text()).toContain('普通搜索')
  })

  it('会话无法刷新时应提供登录回跳和普通搜索入口', async () => {
    recommendCourseResources.mockRejectedValue(new ApiBusinessError(40103, '登录已过期，请重新登录'))

    await submitQuestion()

    expect(wrapper.text()).toContain('登录已失效，请重新登录后继续')
    expect(wrapper.get('a[href="/login?redirect=/assistant"]').text()).toContain('重新登录')
    expect(wrapper.find('a[href="/search"]').exists()).toBe(true)
  })

  it('网络请求失败后应保留普通搜索入口', async () => {
    recommendCourseResources.mockRejectedValue(new Error('network error'))

    await submitQuestion()

    expect(wrapper.text()).toContain('请求失败')
    expect(wrapper.find('a[href="/search"]').exists()).toBe(true)
  })
})
