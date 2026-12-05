<script setup lang="ts">
import { ElButton } from 'element-plus';
import type { TopicScope } from './api';
defineProps<{ scope: TopicScope }>();
const emit = defineEmits<{ create: [] }>();
</script>

<template>
  <section aria-label="专题范围" class="panel" style="margin: 16px 0">
    <h3>专题范围 · 创建后不可修改</h3>
    <p class="muted">{{ scope.scopeType === 'SPACES' ? '空间内后续新增资料会参与研究。' : '仅选定文档参与研究，同空间新增文档不会自动加入。' }}每轮使用当前有权读取的已发布资料，回答不保证穷尽全部资料。</p>
    <ol><li v-for="member in scope.members" :key="member.ordinal">{{ member.status === 'AVAILABLE' ? member.label : '当前不可用' }}</li></ol>
    <ElButton @click="emit('create')">以新范围创建专题</ElButton>
  </section>
</template>
