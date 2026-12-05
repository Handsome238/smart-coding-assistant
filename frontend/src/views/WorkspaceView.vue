<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { SourceType } from '../api/types'
import CodeEditor from '../components/workspace/CodeEditor.vue'
import { capabilities, session } from '../state/session'
import { newDraft, readDraft, saveDraft } from '../state/storage'

const props = defineProps<{ sourceType: SourceType }>()
const owner = computed(() => session.value?.learnerId ?? 'guest')
const draft = ref(newDraft())
const saved = ref(true)
const outputTab = ref<'result' | 'hint' | 'trace'>('result')
const entries = {
  CURATED: {
    title: '精选题库',
    description: '从经过核验的题目出发，练习基础语法与核心算法。',
    step: '选择题目',
  },
  CUSTOM: {
    title: '自定义练习',
    description: '把正在学习的题目带进来，整理要求，再逐步验证自己的想法。',
    step: '整理题目',
  },
  FREE_CODE: {
    title: '自由代码工作台',
    description: '从一段代码开始，记录输入，探索程序的实际行为。',
    step: '准备输入',
  },
} as const
const entry = computed(() => entries[props.sourceType])

// 使用同步观察：身份或入口切换时先切换草稿，再允许后续编辑落盘，避免串档。
watch(
  [owner, () => props.sourceType],
  () => {
    try {
      draft.value = readDraft(localStorage, owner.value, props.sourceType)
      saved.value = true
    } catch {
      draft.value = newDraft()
      saved.value = false
    }
  },
  { immediate: true, flush: 'sync' },
)
watch(
  draft,
  (value) => {
    try {
      saved.value = saveDraft(localStorage, owner.value, props.sourceType, value)
    } catch {
      saved.value = false
    }
  },
  { deep: true, flush: 'sync' },
)

const javaCapability = computed(() =>
  capabilities.value?.languages.find((item) => item.id === 'java'),
)
const currentService = computed(() =>
  javaCapability.value?.run ? '服务已开放运行；工作台接入待完成' : '执行功能尚未接入',
)
</script>

<template>
  <main id="main-content" class="workspace">
    <section class="workspace-heading">
      <div>
        <p class="eyebrow">JAVA · 学习工作台</p>
        <h1>{{ entry.title }}</h1>
        <p class="description">{{ entry.description }}</p>
      </div>
      <span class="save-state" :class="{ warning: !saved }" role="status">{{
        saved ? '草稿保存在本机浏览器' : '本机保存失败，请先复制代码'
      }}</span>
    </section>

    <div class="workspace-grid">
      <section class="panel problem-panel" aria-labelledby="problem-title">
        <div class="panel-heading">
          <span class="step-number">01</span>
          <h2 id="problem-title">{{ entry.step }}</h2>
        </div>
        <div v-if="sourceType === 'CURATED'" class="empty-content">
          <span class="empty-symbol" aria-hidden="true">{ }</span>
          <h3>题库正在准备中</h3>
          <p>已核验的题目将在这里展示。当前可以先在右侧编辑代码，或到自定义练习记录自己的题目。</p>
          <RouterLink to="/custom" class="text-link"
            >进入自定义练习 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <div v-else class="input-fields">
          <template v-if="sourceType === 'CUSTOM'">
            <label for="exercise-title">练习标题</label>
            <input
              id="exercise-title"
              v-model="draft.title"
              maxlength="120"
              placeholder="例如：统计连续子数组的个数"
            />
            <label for="statement">题目要求</label>
            <textarea
              id="statement"
              v-model="draft.statement"
              maxlength="20000"
              rows="8"
              placeholder="粘贴题面，记录输入、输出和约束。"
            />
            <p class="field-help">目前只保存本机草稿，尚未创建服务端个人练习。</p>
          </template>
          <div v-else class="entry-note">
            <strong>Main 程序入口</strong>
            <p>
              编辑单文件 Java 程序，入口为
              <code>Main.main(String[] args)</code>。方法入口和片段讲解将随执行与辅导模块接入。
            </p>
          </div>
          <label for="program-input">标准输入 <span class="muted">stdin</span></label>
          <textarea
            id="program-input"
            v-model="draft.input"
            rows="4"
            placeholder="记录一次运行需要的输入"
            spellcheck="false"
          />
          <template v-if="sourceType === 'CUSTOM'">
            <label for="expected-output">期望输出 <span class="muted">可先记录</span></label>
            <textarea
              id="expected-output"
              v-model="draft.expected"
              rows="3"
              placeholder="由你提供的期望输出，尚未核验"
              spellcheck="false"
            />
            <p class="field-help">
              期望输出不自动成为标准答案；测试确认与版本管理接入后才参与比较。
            </p>
          </template>
        </div>
      </section>

      <section class="panel editor-panel" aria-labelledby="code-title">
        <div class="panel-heading editor-heading">
          <span class="step-number">02</span>
          <h2 id="code-title">编写代码</h2>
          <span class="file-label">Main.java</span>
        </div>
        <CodeEditor v-model="draft.source" />
        <div class="editor-toolbar">
          <span>{{ currentService }}</span><button
            class="primary-button"
            disabled
            aria-describedby="run-reason"
          >
            {{
              sourceType === 'CURATED'
                ? '正式判题'
                : sourceType === 'CUSTOM'
                  ? '运行我的测试'
                  : '运行输入'
            }}
          </button>
        </div>
        <p id="run-reason" class="toolbar-note">运行器接入后，将显示真实编译与执行结果。</p>
      </section>

      <section class="panel result-panel" aria-labelledby="result-title">
        <div class="panel-heading">
          <span class="step-number">03</span>
          <h2 id="result-title">观察与理解</h2>
        </div>
        <div class="result-tabs" aria-label="结果面板">
          <button
            v-for="tab in [
              { id: 'result', label: '运行结果' },
              { id: 'hint', label: '分级提示' },
              { id: 'trace', label: '执行回放' },
            ] as const"
            :key="tab.id"
            :class="{ selected: outputTab === tab.id }"
            :aria-pressed="outputTab === tab.id"
            @click="outputTab = tab.id"
          >
            {{ tab.label }}
          </button>
        </div>
        <div class="result-placeholder" aria-live="polite">
          <template v-if="outputTab === 'result'"
            ><h3>还没有运行记录</h3>
            <p>
              这里将展示真实输出、编译错误与测试比较。普通运行、个人测试匹配和精选正式判题会分别说明。
            </p></template
          >
          <template v-else-if="outputTab === 'hint'"
            ><h3>辅导服务尚未接入</h3>
            <p>
              接入后，提示将结合题意、代码和实际运行证据，按概念方向、条件位置、局部思路逐步展开。
            </p></template
          >
          <template v-else
            ><h3>执行回放尚未接入</h3>
            <p>接入后，这里会显示真实采集的源行、变量、数组和调用栈。</p></template
          >
        </div>
      </section>
    </div>
  </main>
</template>
