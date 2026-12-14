import { shallowRef, watch } from 'vue'
import type { RouteLocationRaw } from 'vue-router'
import { session } from './session'
// 仅保存本页访问过的编辑器入口。目标页仍由业务接口校验身份和版本。
export const lastPractice = shallowRef<{ title: string; to: RouteLocationRaw }>()
watch(
  () => session.value?.learnerId,
  () => {
    lastPractice.value = undefined
  },
  { flush: 'sync' },
)
