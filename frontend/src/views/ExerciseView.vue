<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { capabilities, connectionState, session } from '../state/session'
import { exerciseApi, exerciseError } from '../api/exercises'
import type { ExerciseView, ExerciseDraft } from '../api/types'
import { problemContext } from '../api/code'
import PracticeCode from '../components/workspace/PracticeCode.vue'
import { codeTemplate } from '../state/entry'
import VersionHistory from '../components/workspace/VersionHistory.vue'
import TestEditor from '../components/workspace/TestEditor.vue'
import StatementEditor from '../components/workspace/StatementEditor.vue'
const props = defineProps<{ id: string }>()
const view = ref<ExerciseView>()
const draft = ref<ExerciseDraft>()
const error = ref('')
const message = ref('')
const busy = ref(false)
const dirty = ref(false)
const features = computed(() => capabilities.value?.features)
const active = computed(() =>
  connectionState.value === 'connected' && features.value?.customExerciseDrafts
    ? session.value
    : null,
)
const tab = ref<'draft' | 'tests' | 'history' | 'code'>('draft')
const route = useRoute()
const router = useRouter()
let generation = 0
function selectTab(next: typeof tab.value) {
  if (busy.value) return
  tab.value = next
  void router.replace({ query: next === 'draft' ? {} : { tab: next } })
}
async function refresh(initial = false) {
  const owner = active.value
  if (!owner) return
  const ticket = ++generation
  busy.value = true
  error.value = ''
  try {
    const [detail, raw] = await Promise.all([
      exerciseApi.detail(owner.accessToken, props.id),
      initial ? exerciseApi.draft(owner.accessToken, props.id) : undefined,
    ])
    if (ticket !== generation) return
    if (detail.ownerLearnerId !== owner.learnerId) throw new Error('当前档案无法打开此练习。')
    if (raw && raw.draftRevision !== detail.draftRevision)
      throw new Error('读取时题面发生变化，请重新加载。')
    view.value = detail
    if (raw) {
      draft.value = raw
      const wanted = route.query.tab
      if (
        detail.testSet &&
        (wanted === 'code' ||
          (features.value?.exerciseVersionManagement &&
            (wanted === 'tests' || wanted === 'history')))
      )
        tab.value = wanted
    }
  } catch (e) {
    if (ticket === generation) error.value = exerciseError(e)
  } finally {
    if (ticket === generation) busy.value = false
  }
}
watch(
  active,
  (owner) => {
    generation++
    if (owner) void refresh(!draft.value)
  },
  { immediate: true },
)
function leave() {
  return !busy.value && (!dirty.value || window.confirm('题意编辑尚未保存，确定离开？'))
}
onBeforeRouteLeave(leave)
onBeforeRouteUpdate((to, from) => to.path === from.path || leave())
async function changed(notice: string) {
  message.value = notice
  await refresh()
}
function onSaved(value: ExerciseDraft) {
  draft.value = value
  void changed('题面已保存到草稿修订 ' + value.draftRevision + '。')
}
</script>
<template>
  <main id="main-content" class="workspace practice">
    <div class="row">
      <RouterLink to="/custom" class="back">← 自定义练习</RouterLink>
      <span v-if="view?.testSet" class="save-state"
        >当前题意 v{{ view.testSet.exerciseVersion }} · 测试 v{{ view.testSet.testVersion }}</span
      >
      <span v-else-if="view" class="save-state">待确认</span>
    </div>
    <p v-if="!active" class="entry-note">
      {{
        session
          ? '正在检查连接和草稿服务，请确认后端已开放个人练习。'
          : '请先连接创建此练习的档案。'
      }}
    </p>
    <template v-else>
      <div v-if="error" role="alert" class="issue">
        {{ error }} <button class="secondary-button" @click="refresh(!draft)">重新读取</button>
      </div>
      <p v-if="busy" role="status">正在读取练习…</p>
      <template v-if="view && draft">
        <h1>{{ view.title }}</h1>
        <nav class="switches" aria-label="练习管理">
          <button :aria-pressed="tab === 'draft'" @click="selectTab('draft')">
            题意草稿{{ dirty ? ' · 未保存' : '' }}
          </button>
          <button
            v-if="view.testSet && features?.exerciseVersionManagement"
            :aria-pressed="tab === 'tests'"
            @click="selectTab('tests')"
          >
            测试用例
          </button>
          <button
            v-if="view.testSet && features?.exerciseVersionManagement"
            :aria-pressed="tab === 'history'"
            @click="selectTab('history')"
          >
            版本历史
          </button>
          <button v-if="view.testSet" :aria-pressed="tab === 'code'" @click="selectTab('code')">
            编写代码
          </button>
        </nav>
        <p v-if="message" role="status" class="good">{{ message }}</p>
        <StatementEditor
          v-show="tab === 'draft'"
          :token="active.accessToken"
          :view="view"
          :draft="draft"
          :can-confirm="!!features?.exerciseConfirmation"
          :locked="busy || !!error"
          @dirty="dirty = $event"
          @saved="onSaved"
          @changed="changed"
          @refresh="refresh()"
        />
        <div v-if="tab === 'code' && view.testSet && view.definition" class="stack">
          <div class="panel card">
            <h2>{{ view.definition.title }}</h2>
            <p class="statement-text">{{ view.definition.statement }}</p>
            <p v-for="(line, i) in view.definition.constraints" :key="i">{{ line }}</p>
          </div>
          <PracticeCode
            :ability="view.capabilities"
            :title="view.definition.title"
            :key="view.testSet.exerciseVersion + ':' + view.testSet.testVersion"
            :context="
              problemContext('CUSTOM', id, view.testSet.exerciseVersion, view.testSet.testVersion)
            "
            :entry="view.definition.entrySpec"
            :schema="view.definition.inputSchema"
            :template="codeTemplate(view.definition.entrySpec)"
          />
        </div>
        <VersionHistory
          v-if="tab === 'history' && view.testSet"
          :key="view.testSet.testVersion"
          :token="active.accessToken"
          :id="id"
          :current="view.testSet"
          :locked="busy || !!error"
          @changed="changed"
        />
        <TestEditor
          v-if="tab === 'tests' && view.testSet && view.definition && capabilities"
          :key="view.testSet.testVersion"
          :token="active.accessToken"
          :owner="active.learnerId"
          :id="id"
          :base="view.testSet"
          :definition="view.definition"
          :limits="capabilities.limits"
          :locked="busy || !!error"
          @changed="changed"
          @refresh="refresh()"
        />
      </template>
    </template>
  </main>
</template>
