<template>
  <div class="auth-studio">
    <header class="auth-topbar">
      <RouterLink to="/" class="back-home-link">
        <BrandLogo />
      </RouterLink>

      <div class="auth-topbar-right">
        <RouterLink to="/" class="ghost-link">返回产品介绍</RouterLink>
        <button
          type="button"
          class="theme-icon-btn"
          :title="theme === 'dark' ? '切换到浅色模式' : '切换到深色模式'"
          @click="toggleTheme"
        >
          <el-icon v-if="theme === 'dark'"><Sunny /></el-icon>
          <el-icon v-else><Moon /></el-icon>
        </button>
      </div>
    </header>

    <main class="auth-stage">
      <div class="auth-layout">
        <!-- Left Brand Story Panel -->
        <section class="auth-showcase">
          <div class="showcase-badge">B站视频 AI 知识工作台</div>
          <h2>随时向你看过的每一支长视频提问</h2>
          <p>
            自动提取并清洗 B 站视频字幕，结合向量语义检索与毫秒级时间戳溯源，让公开课、技术分享与深度访谈真正沉淀为你的个人知识库。
          </p>

          <div class="Mini-citation-demo">
            <div class="demo-cite-header">
              <span class="cite-pill">[1] 空降溯源示例</span>
              <span class="cite-time">P1 · 14:28–15:09</span>
            </div>
            <strong>Spring AI Alibaba 入门与 RAG 架构实战</strong>
            <p>“把分 P 号与毫秒级时间戳写入向量元数据，回答即可一键跳转回原视频对应画面。”</p>
          </div>

          <ul class="showcase-highlights">
            <li>支持 BV 链接、50 条并发批量导入与收藏夹勾选</li>
            <li>支持单视频精读模式与跨视频全库综合问答</li>
            <li>独立用户空间隔离，B 站凭证绝不写入浏览器存储</li>
          </ul>
        </section>

        <!-- Right Form Card -->
        <section class="auth-panel surface">
          <div class="auth-panel-head">
            <h1>登录工作台</h1>
            <p>输入账号密码进入你的视频知识空间</p>
          </div>

          <el-alert
            v-if="inlineError"
            class="alert-inline"
            type="error"
            :title="inlineError"
            show-icon
          />

          <el-form :model="form" label-position="top" @submit.prevent="handleSubmit">
            <el-form-item label="用户名">
              <el-input
                v-model.trim="form.username"
                placeholder="请输入用户名"
                size="large"
                :prefix-icon="User"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>

            <el-form-item label="密码">
              <el-input
                v-model.trim="form.password"
                type="password"
                show-password
                placeholder="请输入密码"
                size="large"
                :prefix-icon="Lock"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>

            <el-button
              type="primary"
              size="large"
              class="submit-btn"
              :loading="authStore.loading"
              @click="handleSubmit"
            >
              登录工作台
            </el-button>
          </el-form>

          <div class="auth-switch-row">
            <span>还没有账号？</span>
            <RouterLink to="/register" class="switch-link">免费创建账号</RouterLink>
          </div>

          <div v-if="authStore.canUseDeveloperEntry" class="dev-mode-box">
            <div class="dev-divider">
              <span>本地调试</span>
            </div>
            <el-button
              class="full-width"
              plain
              :loading="authStore.loading"
              @click="handleDeveloperEntry"
            >
              免后端进入本地开发模式
            </el-button>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>

<script setup>
import { Lock, Moon, Sunny, User } from "@element-plus/icons-vue";
import { ElMessage } from "element-plus";
import { reactive, ref } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";

import BrandLogo from "../components/BrandLogo.vue";
import { useTheme } from "../composables/useTheme";
import { useAuthStore } from "../stores/auth";
import { notifyError } from "../utils/error";

const { theme, toggleTheme } = useTheme();

const router = useRouter();
const route = useRoute();
const authStore = useAuthStore();

const inlineError = ref("");
const form = reactive({
  username: "",
  password: "",
});

async function handleSubmit() {
  inlineError.value = "";

  if (!form.username || !form.password) {
    inlineError.value = "用户名和密码不能为空。";
    return;
  }

  try {
    await authStore.login(form);
    ElMessage.success("登录成功");
    await router.push(String(route.query.redirect || "/videos"));
  } catch (error) {
    inlineError.value = notifyError(error).message;
  }
}

async function handleDeveloperEntry() {
  inlineError.value = "";
  try {
    await authStore.enterDeveloperMode();
    ElMessage.success("已进入开发模式");
    await router.push(String(route.query.redirect || "/videos"));
  } catch (error) {
    inlineError.value = notifyError(error).message;
  }
}
</script>

<style scoped>
.auth-studio {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background:
    radial-gradient(580px 300px at 15% 15%, var(--rb-blue-soft), transparent 70%),
    radial-gradient(520px 280px at 85% 85%, var(--rb-pink-soft), transparent 70%),
    var(--rb-bg);
}

.auth-topbar {
  max-width: 1120px;
  width: 100%;
  margin: 0 auto;
  padding: 18px 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.auth-topbar-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.ghost-link {
  font-size: 13.5px;
  font-weight: 500;
  color: var(--rb-text-secondary);
  transition: color 0.15s ease;
}

.ghost-link:hover {
  color: var(--rb-blue);
}

.theme-icon-btn {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  border: 1px solid var(--rb-border);
  background: var(--rb-surface);
  color: var(--rb-text-secondary);
  cursor: pointer;
  transition: all 0.15s ease;
}

.theme-icon-btn:hover {
  border-color: var(--rb-blue-border);
  color: var(--rb-blue);
}

.auth-stage {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px 24px 48px;
}

.auth-layout {
  width: 100%;
  max-width: 980px;
  display: grid;
  grid-template-columns: 1.08fr 0.92fr;
  gap: 48px;
  align-items: center;
}

.auth-showcase {
  padding-right: 12px;
}

.showcase-badge {
  display: inline-block;
  padding: 4px 11px;
  border-radius: 999px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 16px;
}

.auth-showcase h2 {
  margin: 0 0 14px;
  font-size: 30px;
  font-weight: 800;
  line-height: 1.24;
  letter-spacing: -0.02em;
  color: var(--rb-text);
}

.auth-showcase > p {
  margin: 0 0 24px;
  font-size: 14.5px;
  line-height: 1.75;
  color: var(--rb-text-secondary);
}

.Mini-citation-demo {
  padding: 16px 18px;
  border-radius: 12px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-sm);
  margin-bottom: 24px;
}

.demo-cite-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.cite-pill {
  font-size: 12px;
  font-weight: 700;
  color: var(--rb-blue);
}

.cite-time {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
  font-family: var(--rb-font-mono);
  font-size: 11px;
  font-weight: 600;
}

.Mini-citation-demo strong {
  display: block;
  font-size: 13.5px;
  color: var(--rb-text);
  margin-bottom: 4px;
}

.Mini-citation-demo p {
  margin: 0;
  font-size: 12.5px;
  color: var(--rb-text-secondary);
  line-height: 1.55;
}

.showcase-highlights {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 8px;
  font-size: 13.5px;
  color: var(--rb-text-secondary);
}

.auth-panel {
  padding: 34px 32px;
  border-radius: 16px;
  box-shadow: var(--rb-shadow-md);
}

.auth-panel-head {
  margin-bottom: 22px;
}

.auth-panel-head h1 {
  margin: 0 0 6px;
  font-size: 22px;
  font-weight: 750;
  color: var(--rb-text);
}

.auth-panel-head p {
  margin: 0;
  font-size: 13.5px;
  color: var(--rb-text-secondary);
}

.submit-btn {
  width: 100%;
  height: 42px;
  margin-top: 6px;
  font-size: 14.5px;
  font-weight: 600;
}

.auth-switch-row {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid var(--rb-border-soft);
  text-align: center;
  font-size: 13.5px;
  color: var(--rb-text-secondary);
}

.switch-link {
  margin-left: 6px;
  color: var(--rb-blue);
  font-weight: 600;
}

.switch-link:hover {
  text-decoration: underline;
}

.dev-mode-box {
  margin-top: 18px;
}

.dev-divider {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  color: var(--rb-text-muted);
  font-size: 12px;
}

.dev-divider::before,
.dev-divider::after {
  content: "";
  flex: 1;
  height: 1px;
  background: var(--rb-border-soft);
}

@media (max-width: 860px) {
  .auth-layout {
    grid-template-columns: 1fr;
    max-width: 440px;
  }

  .auth-showcase {
    display: none;
  }

  .auth-panel {
    padding: 28px 22px;
  }
}
</style>
