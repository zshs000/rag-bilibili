<template>
  <el-dialog
    :model-value="modelValue"
    title="新建会话"
    width="560px"
    @close="emit('update:modelValue', false)"
  >
    <el-form ref="formRef" :model="form" label-position="top">
      <el-form-item label="会话类型" prop="sessionType">
        <el-radio-group v-model="form.sessionType">
          <el-radio-button v-for="item in SESSION_TYPE_OPTIONS" :key="item.value" :label="item.value">
            {{ item.label }}
          </el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item
        v-if="form.sessionType === 'SINGLE_VIDEO'"
        label="目标视频"
        prop="videoId"
        :error="videoError"
      >
        <el-select
          v-model="form.videoId"
          placeholder="搜索标题或 BV 号"
          class="full-width"
          filterable
          remote
          :remote-method="searchVideos"
          :loading="loadingVideos"
          @change="rememberSelectedVideo"
        >
          <el-option v-for="video in videoOptions" :key="video.id" :label="video.title" :value="video.id">
            <span>{{ video.title }}</span>
            <span class="muted code-text">{{ video.bvid }}</span>
          </el-option>
        </el-select>
        <el-alert v-if="loadError" class="top-gap" type="error" :title="loadError" show-icon />
        <el-button
          v-if="hasMoreVideos"
          class="top-gap"
          text
          :loading="loadingVideos"
          @click="loadVideos(true)"
        >加载更多视频</el-button>
      </el-form-item>
    </el-form>

    <template #footer>
      <div class="toolbar">
        <el-button @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" :loading="loading" @click="handleSubmit">创建并进入对话</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from "vue";

import { SESSION_TYPE_OPTIONS } from "../constants/options";
import { videosApi } from "../api/videos";
import { normalizeError } from "../utils/error";

const props = defineProps({
  modelValue: {
    type: Boolean,
    required: true,
  },
  loading: {
    type: Boolean,
    default: false,
  },
  presetVideoId: {
    type: Number,
    default: null,
  },
});

const emit = defineEmits(["update:modelValue", "submit"]);

const formRef = ref();
const form = reactive({
  sessionType: "SINGLE_VIDEO",
  videoId: null,
});
const videos = ref([]);
const selectedVideo = ref(null);
const loadingVideos = ref(false);
const hasMoreVideos = ref(false);
const nextVideoCursor = ref(null);
const loadError = ref("");
let videoQuery = "";
let requestVersion = 0;

const videoOptions = computed(() => {
  if (selectedVideo.value && !videos.value.some((video) => video.id === selectedVideo.value.id)) {
    return [selectedVideo.value, ...videos.value];
  }
  return videos.value;
});

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      form.sessionType = props.presetVideoId ? "SINGLE_VIDEO" : "ALL_VIDEOS";
      form.videoId = props.presetVideoId || null;
      selectedVideo.value = null;
      videos.value = [];
      videoQuery = "";
      nextVideoCursor.value = null;
      hasMoreVideos.value = false;
      loadError.value = "";
    } else {
      requestVersion += 1;
      loadingVideos.value = false;
    }
  },
  { immediate: true }
);

watch(
  () => props.modelValue && form.sessionType === "SINGLE_VIDEO",
  (active) => {
    if (active) {
      loadVideos();
    } else {
      requestVersion += 1;
      loadingVideos.value = false;
    }
  },
  { immediate: true }
);

onBeforeUnmount(() => { requestVersion += 1; });

function rememberSelectedVideo(id) {
  selectedVideo.value = videoOptions.value.find((video) => video.id === id) || null;
}

function searchVideos(query) {
  videoQuery = query;
  loadVideos();
}

async function loadVideos(append = false) {
  if (!props.modelValue || form.sessionType !== "SINGLE_VIDEO" ||
      (append && (loadingVideos.value || !hasMoreVideos.value))) return;
  const version = ++requestVersion;
  loadingVideos.value = true;
  loadError.value = "";
  if (!append) {
    videos.value = [];
    hasMoreVideos.value = false;
    nextVideoCursor.value = null;
  }
  try {
    const page = await videosApi.page({
      limit: 30,
      q: videoQuery || undefined,
      status: "SUCCESS",
      beforeId: append ? nextVideoCursor.value : undefined,
    });
    if (version !== requestVersion) return;
    const loadedIds = new Set(append ? videos.value.map((video) => video.id) : []);
    videos.value = append
      ? [...videos.value, ...page.items.filter((video) => !loadedIds.has(video.id))]
      : page.items;
    hasMoreVideos.value = page.hasMore;
    nextVideoCursor.value = page.nextCursor;
    if (form.videoId && !selectedVideo.value) {
      selectedVideo.value = videos.value.find((video) => video.id === form.videoId) || null;
      if (!selectedVideo.value) {
        const videoId = form.videoId;
        const video = await videosApi.detail(videoId);
        if (version === requestVersion && form.videoId === videoId) selectedVideo.value = video;
      }
    }
  } catch (error) {
    if (version === requestVersion) loadError.value = normalizeError(error).message;
  } finally {
    if (version === requestVersion) loadingVideos.value = false;
  }
}

const videoError = computed(() =>
  form.sessionType === "SINGLE_VIDEO" && !form.videoId ? "单视频对话必须选择一个视频" : ""
);

function handleSubmit() {
  if (videoError.value) {
    return;
  }
  emit("submit", {
    sessionType: form.sessionType,
    videoId: form.sessionType === "SINGLE_VIDEO" ? form.videoId : null,
  });
}
</script>
