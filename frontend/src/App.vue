<script setup>
import {RouterView} from 'vue-router';import{session}from'./api';
</script>
<template><RouterView/><div v-if="session.notice" class="toast" role="status">{{session.notice}}</div></template>
