<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { editor } from 'monaco-editor'

const props = defineProps<{ modelValue: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()
const host = ref<HTMLDivElement>()
const failed = ref(false)
let instance: editor.IStandaloneCodeEditor | undefined
let disposed = false

onMounted(async () => {
  try {
    const [{ editor: monaco }, { default: EditorWorker }] = await Promise.all([
      import('monaco-editor/editor/editor.api'),
      import('monaco-editor/editor/editor.worker?worker'),
    ])
    await import('monaco-editor/languages/definitions/java/register')
    if (disposed || !host.value) return
    self.MonacoEnvironment = { getWorker: () => new EditorWorker() }
    instance = monaco.create(host.value, {
      value: props.modelValue,
      language: 'java',
      theme: 'vs-dark',
      automaticLayout: true,
      minimap: { enabled: false },
      fontSize: 14,
      lineHeight: 23,
      scrollBeyondLastLine: false,
      padding: { top: 18, bottom: 18 },
      tabSize: 4,
      wordWrap: 'on',
      ariaLabel: 'Java 代码编辑器',
      fixedOverflowWidgets: true,
    })
    instance?.onDidChangeModelContent(() => emit('update:modelValue', instance?.getValue() ?? ''))
  } catch {
    failed.value = true
  }
})

watch(
  () => props.modelValue,
  (value) => {
    if (instance && instance.getValue() !== value) instance.setValue(value)
  },
)
onBeforeUnmount(() => {
  disposed = true
  instance?.getModel()?.dispose()
  instance?.dispose()
})
</script>

<template>
  <div class="editor-shell">
    <textarea
      v-if="failed"
      class="editor-fallback"
      aria-label="Java 代码编辑器"
      :value="modelValue"
      spellcheck="false"
      @input="emit('update:modelValue', ($event.target as HTMLTextAreaElement).value)"
    />
    <div v-else ref="host" class="code-editor" />
  </div>
</template>
