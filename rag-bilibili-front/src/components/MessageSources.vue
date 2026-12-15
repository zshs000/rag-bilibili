<template>
  <div v-if="trustedSources.length" class="message-sources" aria-label="回答来源">
    <div class="source-heading">
      <span>引用视频片段（点击空降 B 站原处）</span>
      <span class="source-count">{{ trustedSources.length }} 处来源</span>
    </div>

    <div class="source-grid">
      <a
        v-for="source in trustedSources"
        :key="source.index"
        class="source-card"
        :href="source.jumpUrl"
        target="_blank"
        rel="noopener noreferrer"
      >
        <div class="source-card-top">
          <span class="source-index">[{{ source.index }}]</span>
          <span class="source-time-pill">
            <svg width="10" height="10" viewBox="0 0 12 12" fill="currentColor" aria-hidden="true">
              <polygon points="3,2 10,6 3,10" />
            </svg>
            {{ formatSourcePosition(source) }}
          </span>
        </div>

        <strong class="source-video-title">{{ source.videoTitle || source.bvid }}</strong>
        <p v-if="source.snippet" class="source-snippet">{{ source.snippet }}</p>
      </a>
    </div>
  </div>
</template>

<script setup>
import { computed } from "vue";
import { isTrustedBilibiliJumpUrl } from "../utils/bilibili-url";

const props = defineProps({
  sources: {
    type: Array,
    default: () => [],
  },
});

const trustedSources = computed(() =>
  props.sources.filter((source) => isTrustedBilibiliJumpUrl(source?.jumpUrl))
);

function formatSourcePosition(source) {
  const start = formatTimestamp(source.startTimeMs);
  const end = formatTimestamp(source.endTimeMs);
  return `P${source.pageNumber || 1} · ${start}–${end}`;
}

function formatTimestamp(timeMs) {
  const seconds = Math.max(0, Number(timeMs || 0) / 1000);
  const minutes = Math.floor(seconds / 60);
  const remaining = Math.floor(seconds % 60).toString().padStart(2, "0");
  return `${minutes}:${remaining}`;
}
</script>

<style scoped>
.message-sources {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--rb-border-soft);
}

.source-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 12px;
  font-weight: 600;
  color: var(--rb-text-muted);
}

.source-count {
  font-family: var(--rb-font-mono);
  font-size: 11px;
}

.source-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 8px;
}

.source-card {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  text-decoration: none;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}

.source-card:hover {
  border-color: var(--rb-blue);
  box-shadow: 0 4px 12px rgba(0, 174, 236, 0.12);
  transform: translateY(-1px);
}

.source-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.source-index {
  font-family: var(--rb-font-mono);
  font-size: 12px;
  font-weight: 700;
  color: var(--rb-blue);
}

.source-time-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
  font-family: var(--rb-font-mono);
  font-size: 11px;
  font-weight: 600;
}

.source-video-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--rb-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.source-snippet {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--rb-text-secondary);
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}
</style>
