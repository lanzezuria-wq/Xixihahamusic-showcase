<script setup>
import { net } from '../api';
</script>

<template>
  <div class="loadbar" :class="{ on: net.pending > 0 }" aria-hidden="true"><i></i></div>
</template>
