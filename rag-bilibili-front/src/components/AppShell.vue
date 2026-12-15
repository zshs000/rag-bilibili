<template>
  <div class="workspace-shell" :class="{ 'is-full-height': fullHeight }">
    <div
      v-if="mobileMenuOpen"
      class="sidebar-backdrop"
      @click="mobileMenuOpen = false"
    />

    <aside class="workspace-sidebar" :class="{ 'is-open': mobileMenuOpen }">
      <div class="sidebar-top">
        <RouterLink to="/videos" class="brand-link" @click="mobileMenuOpen = false">
          <BrandLogo tagline="视频知识库工作台" />
        </RouterLink>

        <button type="button" class="new-chat-btn" @click="openQuickSessionDialog">
          <el-icon><Plus /></el-icon>
          <span>新建 AI 问答</span>
        </button>
      </div>

      <div class="sidebar-section">
        <div class="sidebar-heading">工作台</div>
        <nav class="sidebar-nav" aria-label="主导航">
          <RouterLink
            v-for="item in navItems"
            :key="item.name"
            class="sidebar-nav-item"
            :class="{ active: route.name === item.name }"
            :to="{ name: item.name }"
            @click="mobileMenuOpen = false"
          >
            <el-icon class="nav-item-icon"><component :is="item.icon" /></el-icon>
            <span class="nav-item-label">{{ item.label }}</span>
          </RouterLink>
        </nav>
      </div>

      <div class="sidebar-section sidebar-sessions">
        <div class="sidebar-heading-row">
          <span class="sidebar-heading">最近对话</span>
          <RouterLink
            to="/sessions"
            class="sidebar-more-link"
            @click="mobileMenuOpen = false"
          >
            管理
          </RouterLink>
        </div>

        <div v-if="recentSessions.length" class="recent-session-list">
          <RouterLink
            v-for="item in recentSessions"
            :key="item.id"
            :to="{ name: 'chat', params: { sessionId: item.id } }"
            class="recent-session-item"
            :class="{ active: activeSessionId === item.id }"
            :title="item.videoTitle || '全部视频知识库'"
            @click="mobileMenuOpen = false"
          >
            <span
              class="session-scope-dot"
              :class="item.sessionType === 'ALL_VIDEOS' ? 'all' : 'single'"
            />
            <span class="recent-session-title">
              {{ item.videoTitle || "全部视频知识库" }}
            </span>
          </RouterLink>
        </div>
        <div v-else class="sidebar-empty-hint">
          暂无历史对话，点击上方按钮即可开始提问。
        </div>
      </div>

      <div class="sidebar-footer">
        <div class="user-profile">
          <div class="user-avatar">
            {{ (authStore.user?.username || "U")[0].toUpperCase() }}
          </div>
          <div class="user-meta">
            <strong class="user-name">{{ authStore.user?.username || "访客" }}</strong>
            <span class="user-badge">
              {{ authStore.isDeveloperMode ? "本地开发模式" : "在线工作空间" }}
            </span>
          </div>
        </div>

        <div class="footer-icon-actions">
          <button
            type="button"
            class="icon-action-btn"
            :title="theme === 'dark' ? '切换到浅色模式' : '切换到深色模式'"
            @click="toggleTheme"
          >
            <el-icon v-if="theme === 'dark'"><Sunny /></el-icon>
            <el-icon v-else><Moon /></el-icon>
          </button>
          <button
            type="button"
            class="icon-action-btn danger"
            title="退出登录"
            @click="handleLogout"
          >
            <el-icon><SwitchButton /></el-icon>
          </button>
        </div>
      </div>
    </aside>

    <div class="workspace-main">
      <header class="workspace-topbar">
        <div class="topbar-left">
          <button
            type="button"
            class="mobile-menu-trigger"
            aria-label="打开导航菜单"
            @click="mobileMenuOpen = true"
          >
            <el-icon><Menu /></el-icon>
          </button>

          <div class="topbar-titles">
            <div class="topbar-title-row">
              <h1 class="topbar-title">{{ title }}</h1>
              <slot name="title-suffix" />
            </div>
            <p v-if="subtitle && !fullHeight" class="topbar-subtitle">{{ subtitle }}</p>
          </div>
        </div>

        <div class="topbar-actions">
          <slot name="header-actions" />
        </div>
      </header>

      <main class="workspace-body" :class="{ 'body-full-height': fullHeight }">
        <div :class="fullHeight ? 'workspace-canvas-full' : 'workspace-canvas'">
          <slot />
        </div>
      </main>
    </div>

    <SessionDialog
      v-model="quickDialogVisible"
      :loading="creatingSession"
      @submit="handleQuickCreateSession"
    />
  </div>
</template>

<script setup>
import { ChatDotRound, Collection, Download, Menu, Moon, Plus, Sunny, SwitchButton } from "@element-plus/icons-vue";
import { ElMessage } from "element-plus";
import { computed, onMounted, ref } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";

import { sessionsApi } from "../api/sessions";
import { useTheme } from "../composables/useTheme";
import { useAuthStore } from "../stores/auth";
import { notifyError } from "../utils/error";
import BrandLogo from "./BrandLogo.vue";
import SessionDialog from "./SessionDialog.vue";

defineProps({
  eyebrow: {
    type: String,
    default: "",
  },
  title: {
    type: String,
    required: true,
  },
  subtitle: {
    type: String,
    default: "",
  },
  fullHeight: {
    type: Boolean,
    default: false,
  },
});

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const { theme, toggleTheme } = useTheme();

const mobileMenuOpen = ref(false);
const recentSessions = ref([]);
const quickDialogVisible = ref(false);
const creatingSession = ref(false);

const activeSessionId = computed(() =>
  route.name === "chat" ? Number(route.params.sessionId) : null
);

const navItems = [
  { name: "videos", label: "视频资料库", icon: Collection },
  { name: "import", label: "导入中心", icon: Download },
  { name: "sessions", label: "全部会话", icon: ChatDotRound },
];

onMounted(() => {
  loadRecentSessions();
});

async function loadRecentSessions() {
  if (!authStore.isAuthenticated) return;
  try {
    const page = await sessionsApi.page({ limit: 12 });
    recentSessions.value = page.items || [];
  } catch {
    // 侧边栏快捷列表静默降级，不打断主视图
  }
}

function openQuickSessionDialog() {
  mobileMenuOpen.value = false;
  quickDialogVisible.value = true;
}

async function handleQuickCreateSession(payload) {
  creatingSession.value = true;
  try {
    const session = await sessionsApi.create(payload);
    quickDialogVisible.value = false;
    ElMessage.success("会话已创建");
    await loadRecentSessions();
    await router.push({ name: "chat", params: { sessionId: session.id } });
  } catch (error) {
    notifyError(error);
  } finally {
    creatingSession.value = false;
  }
}

async function handleLogout() {
  try {
    await authStore.logout();
    ElMessage.success("已退出登录");
    await router.push({ name: "login" });
  } catch (error) {
    notifyError(error);
  }
}
</script>

<style scoped>
.workspace-shell {
  display: grid;
  grid-template-columns: var(--rb-sidebar-width) minmax(0, 1fr);
  min-height: 100vh;
  background: var(--rb-bg);
}

.workspace-shell.is-full-height {
  height: 100vh;
  overflow: hidden;
}

/* Sidebar */
.workspace-sidebar {
  position: sticky;
  top: 0;
  z-index: 30;
  display: flex;
  flex-direction: column;
  height: 100vh;
  padding: 16px 12px;
  background: var(--rb-sidebar-bg);
  border-right: 1px solid var(--rb-border);
  overflow: hidden;
}

.sidebar-top {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 4px 6px 14px;
  border-bottom: 1px solid var(--rb-border-soft);
}

.brand-link {
  display: inline-flex;
  align-items: center;
  border-radius: 8px;
}

.new-chat-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  height: 38px;
  padding: 0 14px;
  border: 1px solid var(--rb-blue-border);
  border-radius: 9px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.16s ease;
}

.new-chat-btn:hover {
  background: var(--rb-blue);
  border-color: var(--rb-blue);
  color: #ffffff;
  box-shadow: 0 4px 12px rgba(0, 174, 236, 0.22);
}

.sidebar-section {
  margin-top: 16px;
  padding: 0 4px;
}

.sidebar-heading-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 8px;
  margin-bottom: 6px;
}

.sidebar-heading {
  display: block;
  padding: 0 8px;
  margin-bottom: 6px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--rb-text-muted);
  text-transform: uppercase;
}

.sidebar-heading-row .sidebar-heading {
  padding: 0;
  margin-bottom: 0;
}

.sidebar-more-link {
  font-size: 12px;
  color: var(--rb-text-muted);
  transition: color 0.15s ease;
}

.sidebar-more-link:hover {
  color: var(--rb-blue);
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.sidebar-nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 36px;
  padding: 0 10px;
  border-radius: 8px;
  color: var(--rb-text-secondary);
  font-size: 13.5px;
  font-weight: 500;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.sidebar-nav-item:hover {
  background: var(--rb-surface-hover);
  color: var(--rb-text);
}

.sidebar-nav-item.active {
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-weight: 600;
}

.nav-item-icon {
  font-size: 16px;
}

/* Recent Sessions */
.sidebar-sessions {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.recent-session-list {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-right: 2px;
}

.recent-session-item {
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 34px;
  padding: 6px 10px;
  border-radius: 8px;
  color: var(--rb-text-secondary);
  font-size: 13px;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.recent-session-item:hover {
  background: var(--rb-surface-hover);
  color: var(--rb-text);
}

.recent-session-item.active {
  background: var(--rb-bg-subtle);
  color: var(--rb-text);
  font-weight: 600;
}

.session-scope-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
}

.session-scope-dot.single {
  background: var(--rb-blue);
}

.session-scope-dot.all {
  background: var(--rb-pink);
}

.recent-session-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sidebar-empty-hint {
  padding: 12px 10px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--rb-text-muted);
}

/* Sidebar Footer */
.sidebar-footer {
  margin-top: auto;
  padding: 12px 6px 2px;
  border-top: 1px solid var(--rb-border-soft);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.user-profile {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.user-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, var(--rb-blue) 0%, var(--rb-pink) 100%);
  color: #ffffff;
  font-size: 13px;
  font-weight: 700;
  flex-shrink: 0;
}

.user-meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--rb-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-badge {
  font-size: 11px;
  color: var(--rb-text-muted);
}

.footer-icon-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.icon-action-btn {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--rb-text-secondary);
  cursor: pointer;
  transition: all 0.15s ease;
}

.icon-action-btn:hover {
  background: var(--rb-surface-hover);
  color: var(--rb-text);
}

.icon-action-btn.danger:hover {
  background: var(--rb-danger-soft);
  color: var(--rb-danger);
}

/* Main Workspace */
.workspace-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.is-full-height .workspace-main {
  height: 100vh;
  overflow: hidden;
}

.workspace-topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  min-height: 58px;
  padding: 10px 24px;
  background: var(--rb-header-bg);
  backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--rb-border);
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.mobile-menu-trigger {
  display: none;
  width: 34px;
  height: 34px;
  place-items: center;
  border: 1px solid var(--rb-border);
  border-radius: 8px;
  background: var(--rb-surface);
  color: var(--rb-text);
  cursor: pointer;
}

.topbar-titles {
  min-width: 0;
}

.topbar-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.topbar-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--rb-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.topbar-subtitle {
  margin: 2px 0 0;
  font-size: 12.5px;
  color: var(--rb-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.workspace-body {
  flex: 1;
  padding: 20px 24px 32px;
}

.workspace-canvas {
  max-width: 1280px;
  margin: 0 auto;
}

.workspace-body.body-full-height {
  padding: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.workspace-canvas-full {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.sidebar-backdrop {
  display: none;
}

@media (max-width: 900px) {
  .workspace-shell {
    grid-template-columns: 1fr;
  }

  .workspace-sidebar {
    position: fixed;
    left: 0;
    top: 0;
    bottom: 0;
    width: 272px;
    transform: translateX(-100%);
    transition: transform 0.22s ease;
    box-shadow: var(--rb-shadow-lg);
  }

  .workspace-sidebar.is-open {
    transform: translateX(0);
  }

  .sidebar-backdrop {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 25;
    background: rgba(15, 17, 21, 0.45);
  }

  .mobile-menu-trigger {
    display: grid;
  }

  .workspace-topbar {
    padding: 10px 16px;
  }

  .workspace-body {
    padding: 16px;
  }
}
</style>
