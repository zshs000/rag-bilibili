<template>
  <div class="empty-block">
    <StatusPill :label="badge" tone="primary" />
    <h3>{{ title }}</h3>
    <p>{{ description }}</p>
    <div v-if="$slots.default" class="empty-actions">
      <slot />
    </div>
  </div>
</template>

<script setup>
import StatusPill from "./StatusPill.vue";

defineProps({
  badge: {
    type: String,
    default: "EMPTY",
  },
  title: {
    type: String,
    required: true,
  },
  description: {
    type: String,
    required: true,
  },
});
</script>

<style scoped>
.empty-actions {
  margin-top: 6px;
}
</style>
