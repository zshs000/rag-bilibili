<template>
  <RouterView :key="route.path" />
</template>

<script setup>
import { RouterView, useRoute } from "vue-router";

const route = useRoute();
</script>
