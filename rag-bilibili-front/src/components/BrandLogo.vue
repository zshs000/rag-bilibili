<template>
  <span class="brand-logo" :class="`size-${size}`">
    <span class="brand-mark" aria-hidden="true">
      <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
        <path
          d="M10.5 4.5L14 8.2M21.5 4.5L18 8.2"
          stroke="currentColor"
          stroke-width="2.2"
          stroke-linecap="round"
        />
        <rect
          x="4"
          y="8"
          width="24"
          height="18"
          rx="5.5"
          fill="currentColor"
          fill-opacity="0.14"
          stroke="currentColor"
          stroke-width="2.1"
        />
        <path
          d="M12.5 14.2L12.5 19.8L17.6 17L12.5 14.2Z"
          fill="currentColor"
        />
        <circle cx="21" cy="14.5" r="1.6" class="brand-spark" />
      </svg>
    </span>
    <span v-if="!compact" class="brand-copy">
      <strong class="brand-name">RAG Bilibili</strong>
      <span v-if="tagline" class="brand-tagline">{{ tagline }}</span>
    </span>
  </span>
</template>

<script setup>
defineProps({
  size: {
    type: String,
    default: "md",
  },
  tagline: {
    type: String,
    default: "",
  },
  compact: {
    type: Boolean,
    default: false,
  },
});
</script>

<style scoped>
.brand-logo {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  user-select: none;
}

.brand-mark {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: linear-gradient(135deg, var(--rb-blue) 0%, #0095d9 100%);
  color: #ffffff;
  box-shadow: 0 4px 12px rgba(0, 174, 236, 0.24);
  flex-shrink: 0;
}

.brand-mark svg {
  width: 21px;
  height: 21px;
}

.brand-spark {
  fill: #ffd1df;
}

.size-lg .brand-mark {
  width: 40px;
  height: 40px;
  border-radius: 11px;
}

.size-lg .brand-mark svg {
  width: 24px;
  height: 24px;
}

.size-sm .brand-mark {
  width: 28px;
  height: 28px;
  border-radius: 8px;
}

.size-sm .brand-mark svg {
  width: 17px;
  height: 17px;
}

.brand-copy {
  display: flex;
  flex-direction: column;
  line-height: 1.2;
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--rb-text);
}

.size-lg .brand-name {
  font-size: 17px;
}

.brand-tagline {
  margin-top: 2px;
  font-size: 11px;
  font-weight: 500;
  color: var(--rb-text-muted);
}
</style>
