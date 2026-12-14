<script setup>
defineProps({page:Number,total:Number,size:{type:Number,default:20}});defineEmits(['change']);
</script>
<template><div v-if="total>size" class="pagination"><button class="button secondary" :disabled="page<=1" @click="$emit('change',page-1)">上一页</button><span>{{page}} / {{Math.ceil(total/size)}} · {{total}} 项</span><button class="button secondary" :disabled="page*size>=total" @click="$emit('change',page+1)">下一页</button></div></template>
