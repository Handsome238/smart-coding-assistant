<script setup lang="ts">
import { parameters, type Entry } from '../../state/entry'
import type { CaseRow } from '../../state/cases'
const props = defineProps<{ entry: Entry; row: CaseRow }>()
const params = parameters(props.entry)
const main = props.entry.mode === 'JAVA_MAIN'
</script>
<template>
  <label v-for="(p, j) in params" :key="p.name"
    >{{ p.name }} · {{ p.type }}
    <textarea
      v-model="row.inputs[j]"
      :rows="main ? 3 : 1"
      spellcheck="false"
      @input="row.confirmed = false"
    />
  </label>
  <label class="check"
    ><input
      type="checkbox"
      v-model="row.expectedProvided"
      @change="row.confirmed = false"
    />填写期望值</label
  >
  <template v-if="row.expectedProvided">
    <label
      >期望输出 · {{ main ? 'stdout' : entry.returnType
      }}<textarea v-model="row.expected" :rows="main ? 3 : 1" @input="row.confirmed = false" />
    </label>
    <label v-if="main" class="check"
      ><input
        type="checkbox"
        v-model="row.ignoreNewline"
        @change="row.confirmed = false"
      />忽略一个末尾换行</label
    >
    <label class="check"
      ><input type="checkbox" v-model="row.confirmed" />我已核对本例的输入与期望输出</label
    >
  </template>
</template>
