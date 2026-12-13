<script setup lang="ts">
import { session } from '../state/session'
const doors = [
  {
    to: '/custom',
    name: '自定义练习',
    symbol: '{ }',
    description: '粘贴题目，确认方法参数和约束，保存自己的测试用例。',
    action: '整理题目',
  },
  {
    to: '/curated',
    name: '精选题库',
    symbol: '[ ]',
    description: '按难度和知识点选择已发布的题目，查看样例和 Java 模板。',
    action: '浏览题库',
  },
  {
    to: '/free',
    name: '自由代码',
    symbol: '</>',
    description: '从完整程序、静态方法或一段代码开始，随时回到本机草稿。',
    action: '打开编辑器',
  },
]
</script>
<template>
  <main id="main-content" class="workspace home">
    <p class="eyebrow">JAVA · 学习工作台</p>
    <h1>今天从哪里开始？</h1>
    <p class="description">
      {{
        session
          ? '打开自定义练习中的“我的练习”，可以继续上次的题目。'
          : '建立匿名档案即可保存个人练习。也可以直接在本机写代码。'
      }}
    </p>
    <div class="doors">
      <RouterLink class="door" v-for="item in doors" :key="item.to" :to="item.to">
        <span class="symbol" aria-hidden="true">{{ item.symbol }}</span>
        <h2>{{ item.name }}</h2>
        <p>{{ item.description }}</p>
        <span class="enter">{{ item.action }} <span aria-hidden="true">→</span></span>
      </RouterLink>
    </div>
  </main>
</template>
<style scoped>
.home {
  max-width: 1180px;
  padding-block: clamp(36px, 7vw, 96px);
}
.home h1 {
  font-size: clamp(28px, 4vw, 42px);
  margin-block: 12px;
}
.doors {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
  margin-top: 36px;
}
.door {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--border);
  padding: 30px;
  border-radius: 14px;
  text-decoration: none;
  background: white;
  transition: box-shadow 0.16s;
}
.door:hover {
  box-shadow: 0 8px 24px #17302814;
  border-color: #76a797;
}
.door:first-child {
  background: #163f34;
  color: white;
}
.door h2 {
  font-size: 22px;
  margin: 28px 0 10px;
}
.symbol {
  font:
    600 26px Consolas,
    monospace;
  color: var(--accent);
}
.door p {
  font-size: 14px;
  line-height: 1.85;
  color: #50665e;
}
.enter {
  margin-top: auto;
  padding-top: 34px;
  display: flex;
  justify-content: space-between;
  font-weight: 600;
  font-size: 14px;
  color: var(--accent);
}
.door:first-child :is(.symbol, .enter) {
  color: #b4efd0;
}
.door:first-child p {
  color: #d1e6dc;
}
@media (max-width: 760px) {
  .doors {
    grid-template-columns: 1fr;
  }
  .door {
    padding: 22px;
  }
  .door h2 {
    margin-top: 8px;
  }
  .enter {
    padding-top: 16px;
  }
}
</style>
