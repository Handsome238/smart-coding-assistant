import type {
  CreateExercise,
  ExerciseDefinition,
  ExerciseDraft,
  JavaType,
  ValueSchema,
  TestCase,
  TestCaseWrite,
} from '../api/types'
import { defaultCode } from './storage'
export const javaTypes: JavaType[] = [
  'int',
  'long',
  'boolean',
  'String',
  'int[]',
  'long[]',
  'String[]',
]
export type Entry = ExerciseDefinition['entrySpec']
export type MethodEntry = Extract<Entry, { mode: 'JAVA_METHOD' }>
export function mainEntry(): Entry {
  return {
    mode: 'JAVA_MAIN',
    className: 'Main',
    methodName: 'main',
    parameters: [{ name: 'args', type: 'String[]' }],
    returnType: 'void',
  }
}
export function methodEntry(): MethodEntry {
  return {
    mode: 'JAVA_METHOD',
    className: 'Solution',
    methodName: 'solve',
    parameters: [],
    returnType: 'int',
  }
}
const keywords = new Set(
  'abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null _'.split(
    ' ',
  ),
)
function identifier(name: string) {
  return (
    /^[\p{L}\p{Nl}\p{Sc}\p{Pc}][\p{L}\p{Nl}\p{Sc}\p{Pc}\p{Mn}\p{Mc}\p{Nd}]*$/u.test(name) &&
    !keywords.has(name)
  )
}
export function entryIssue(entry: Entry) {
  if (entry.mode === 'JAVA_MAIN') return ''
  if (!identifier(entry.methodName)) return '请填写合法的 Java 方法名，不能使用关键字。'
  const names = entry.parameters.map((p) => p.name)
  if (names.some((name) => !identifier(name))) return '参数名应为合法 Java 标识符。'
  if (new Set(names).size !== names.length) return '参数名不能重复。'
  return ''
}
export function signature(entry: Entry) {
  return (
    'public static ' +
    entry.returnType +
    ' ' +
    entry.methodName +
    '(' +
    entry.parameters.map((p) => p.type + ' ' + p.name).join(', ') +
    ')'
  )
}
export function codeTemplate(entry: Entry) {
  if (entry.mode === 'JAVA_MAIN') return defaultCode
  return (
    'public class Solution {\n    ' +
    signature(entry) +
    ' {\n        // 在此完成方法\n        throw new UnsupportedOperationException();\n    }\n}\n'
  )
}
export function parameters(entry: Entry): { name: string; type: JavaType }[] {
  return entry.mode === 'JAVA_MAIN' ? [{ name: 'stdin', type: 'String' }] : entry.parameters
}
function schema(type: JavaType): ValueSchema {
  switch (type) {
    case 'int':
      return { type: 'integer' }
    case 'long':
      return { type: 'string', pattern: '^-?(0|[1-9][0-9]*)$' }
    case 'boolean':
      return { type: 'boolean' }
    case 'String':
      return { type: 'string' }
    case 'int[]':
      return { type: 'array', items: { type: 'integer' } }
    case 'long[]':
      return { type: 'array', items: { type: 'string', pattern: '^-?(0|[1-9][0-9]*)$' } }
    case 'String[]':
      return { type: 'array', items: { type: 'string' } }
  }
}
export function definitionFor(
  raw: Pick<ExerciseDraft, 'title' | 'rawStatement'>,
  entry: Entry,
  existing?: ExerciseDefinition | null,
): ExerciseDefinition {
  const ps = parameters(entry)
  const previous = existing && existing.entrySpec.mode === entry.mode ? existing : null
  const properties = Object.fromEntries(
    ps.map((p) => {
      const keep =
        previous &&
        parameters(previous.entrySpec).some((old) => old.name === p.name && old.type === p.type)
      return [p.name, keep ? previous.inputSchema.properties[p.name] : schema(p.type)]
    }),
  )
  return {
    title: raw.title,
    statement: raw.rawStatement,
    entrySpec: entry,
    inputSchema: {
      type: 'object',
      properties,
      required: ps.map((p) => p.name),
      additionalProperties: false,
    },
    outputSchema:
      previous?.entrySpec.returnType === entry.returnType
        ? previous.outputSchema
        : schema(entry.returnType === 'void' ? 'String' : entry.returnType),
    constraints: existing?.constraints ?? [],
    constraintsConfirmed: false,
    constraintSchema: null,
  }
}
export function writableCase(c: TestCase): TestCaseWrite {
  return {
    caseId: c.caseId,
    input: c.input,
    expectedProvided: c.expectedProvided,
    expected: c.expected,
    comparator: c.comparator,
    userConfirmed: c.expectedProvided,
  }
}
export function emptyEntry(mode: CreateExercise['entryMode']) {
  return mode === 'JAVA_METHOD' ? methodEntry() : mainEntry()
}

export function freeEntrySpec(mode: Entry, explainOnly: boolean) {
  return explainOnly
    ? {
        mode: 'EXPLAIN_ONLY' as const,
        className: null,
        methodName: null,
        parameters: [],
        returnType: null,
      }
    : mode
}
