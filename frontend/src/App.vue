<script setup lang="ts">
import { onMounted, ref } from 'vue'
import {
  connectionMessage,
  connectionState,
  createSession,
  logout,
  refreshSession,
  session,
  sessionBusy,
} from './state/session'
const displayName = ref('')
onMounted(refreshSession)
async function connect() {
  const value = displayName.value.trim()
  if (value && [...value].length <= 24) await createSession(value)
}
</script>

<template>
  <a href="#main-content" class="skip-link">跳到工作台</a>
  <header class="site-header">
    <RouterLink class="brand" to="/"
      ><span class="brand-mark" aria-hidden="true">&lt;/&gt;</span
      ><span>智能编程学习助手<small>写下想法，看清过程</small></span></RouterLink
    >
    <div class="session-area">
      <template v-if="session">
        <span class="session-status"
          ><span class="status-dot" :class="{ connected: connectionState === 'connected' }" />{{
            session.displayName
          }}
          ·
          {{
            connectionState === 'connected'
              ? '已连接'
              : connectionState === 'checking'
                ? '连接中'
                : '暂未连接'
          }}</span
        >
        <button
          v-if="connectionState === 'offline'"
          class="plain-button"
          :disabled="sessionBusy"
          @click="refreshSession"
        >
          重试连接
        </button>
        <button class="plain-button" :disabled="sessionBusy" @click="logout">
          退出并清除本机草稿
        </button>
      </template>
      <form v-else class="session-form" @submit.prevent="connect">
        <label class="sr-only" for="display-name">匿名档案显示名</label>
        <input
          id="display-name"
          v-model="displayName"
          maxlength="24"
          placeholder="输入显示名"
          autocomplete="nickname"
          :disabled="sessionBusy"
          required
        />
        <button class="secondary-button" :disabled="sessionBusy || !displayName.trim()">
          {{ sessionBusy ? '正在连接…' : '建立匿名档案' }}
        </button>
      </form>
    </div>
  </header>
  <nav class="entry-nav" aria-label="学习入口">
    <RouterLink to="/">首页</RouterLink>
    <RouterLink to="/curated">精选题库<span>可靠题目</span></RouterLink>
    <RouterLink to="/custom" :class="{ 'router-link-active': $route.path.startsWith('/custom/') }"
      >自定义练习<span>练习你的题目</span></RouterLink
    >
    <RouterLink to="/free">自由代码工作台<span>直接开始编写</span></RouterLink>
  </nav>
  <div v-if="connectionMessage" class="connection-notice" role="status">
    {{ connectionMessage }}
  </div>
  <RouterView :key="$route.path + ':' + (session?.learnerId ?? 'guest')" />
  <footer class="site-footer">
    <span>Java 学习与算法练习</span
    ><span>本机草稿按入口与档案区分；清除浏览器数据后无法恢复。</span>
  </footer>
</template>
