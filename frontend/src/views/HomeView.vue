<script setup lang="ts">
import { session, connectionState } from '../state/session'
import { lastPractice } from '../state/lastPractice'
import custom from '../assets/custom.svg'
import curated from '../assets/curated.svg'
import free from '../assets/free.svg'
const doors = [
  {
    to: '/custom',
    icon: custom,
    name: '自定义练习',
    description: '粘贴自己的题目，整理约束和用例',
  },
  { to: '/curated', icon: curated, name: '精选题库', description: '按难度和知识点挑一道题' },
  { to: '/free', icon: free, name: '自由代码', description: '打开 Java 编辑器，随手写一段代码' },
]
</script>
<template>
  <main id="main-content" class="home">
    <div class="hero">
      <img src="../assets/buddy.svg" alt="" />
      <span class="pill">今日练习　/　Java</span>
      <h1>{{ session?.displayName || '你好' }}，开写吧！</h1>
      <p v-if="lastPractice">上次打开了「{{ lastPractice.title }}」</p>
      <p v-else>
        {{
          connectionState === 'connected'
            ? '从自己的题目开始，或者来题库挑一道挑战。'
            : '可以先在本机写代码，连接匿名档案后可同步草稿。'
        }}
      </p>
      <RouterLink
        class="btn"
        :to="lastPractice?.to ?? (connectionState === 'connected' ? '/curated' : '/free')"
        >{{ lastPractice ? '继续挑战' : connectionState === 'connected' ? '去选题' : '开始写代码'
        }}<span aria-hidden="true">→</span></RouterLink
      >
    </div>
    <h2>今天从哪里开始？</h2>
    <div class="tilegrid">
      <RouterLink v-for="door in doors" :key="door.to" :to="door.to" class="door"
        ><img :src="door.icon" alt="" /><span aria-hidden="true">↗</span><b>{{ door.name }}</b>
        <p>{{ door.description }}</p></RouterLink
      >
    </div>
  </main>
</template>
