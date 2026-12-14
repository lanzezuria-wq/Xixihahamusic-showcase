<script setup>
defineProps({
  rows: { type: Number, default: 5 },
  variant: { type: String, default: 'row' },
});
</script>

<template>
  <div v-if="variant === 'album'" class="album-grid" aria-label="正在加载" aria-busy="true">
    <div v-for="i in rows" :key="i" class="skeleton"></div>
  </div>

  <div v-else-if="variant === 'detail'" class="skeleton-detail" aria-label="正在加载" aria-busy="true">
    <div class="skeleton skeleton-square"></div>
    <div class="skeleton-holder">
      <i class="skeleton-line w70"></i>
      <i class="skeleton-line w40"></i>
      <i class="skeleton-line w55"></i>
    </div>
  </div>

  <div v-else class="skeleton-rows" aria-label="正在加载" aria-busy="true">
    <div v-for="i in rows" :key="i" class="skeleton-row">
      <span class="skeleton-dot"></span>
      <div class="skeleton-holder">
        <i class="skeleton-line w60"></i>
        <i class="skeleton-line w35"></i>
      </div>
    </div>
  </div>
</template>
