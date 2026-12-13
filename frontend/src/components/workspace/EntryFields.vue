<script setup lang="ts">
import { javaTypes, entryIssue, emptyEntry, signature, type Entry } from '../../state/entry'
const props = defineProps<{ confirmSwitch?: boolean }>()
function switchMode(e: Event) {
  const select = e.target as HTMLSelectElement
  if (
    props.confirmSwitch &&
    !window.confirm('确定切换 Java 入口？代码将保留，后续提交使用新入口。')
  ) {
    select.value = entry.value.mode
    return
  }
  entry.value = emptyEntry(select.value === 'JAVA_METHOD' ? 'JAVA_METHOD' : 'JAVA_MAIN')
}
const entry = defineModel<Entry>({ required: true })
</script>
<template>
  <div class="stack">
    <label
      >Java 入口
      <select :value="entry.mode" @change="switchMode">
        <option value="JAVA_MAIN">Main 程序</option>
        <option value="JAVA_METHOD">Solution 静态方法</option>
      </select>
    </label>
    <template v-if="entry.mode === 'JAVA_METHOD'">
      <div class="pair">
        <label>方法名<input v-model="entry.methodName" spellcheck="false" /></label>
        <label
          >返回类型<select v-model="entry.returnType">
            <option v-for="type in javaTypes" :key="type">{{ type }}</option>
          </select></label
        >
      </div>
      <div v-for="(p, i) in entry.parameters" :key="i" class="param-row">
        <label
          >参数 {{ i + 1 }}<input v-model="p.name" placeholder="参数名" spellcheck="false"
        /></label>
        <label
          >类型<select v-model="p.type">
            <option v-for="type in javaTypes" :key="type">{{ type }}</option>
          </select></label
        >
        <button class="plain-button" type="button" @click="entry.parameters.splice(i, 1)">
          移除
        </button>
      </div>
      <button
        class="secondary-button"
        type="button"
        @click="entry.parameters.push({ name: '', type: 'int' })"
      >
        ＋ 添加参数
      </button>
    </template>
    <p v-if="entryIssue(entry)" class="issue">{{ entryIssue(entry) }}</p>
    <code v-else class="signature">{{ signature(entry) }}</code>
  </div>
</template>
