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
          <div class="showcase-badge">独立私密知识空间</div>
          <h2>用 30 秒开启你的 B 站第二大脑</h2>
          <p>
            注册后即可拥有完全隔离的个人视频资料库与多轮问答历史。无论是考研网课、硬核编程系列还是长篇商业访谈，都能随存随问。
          </p>

          <div class="benefit-cards">
            <div class="benefit-item surface">
              <strong>多租户严格隔离</strong>
              <span>视频分片、会话与向量均绑定独立用户 ID，互不可见。</span>
            </div>
            <div class="benefit-item surface">
              <strong>异步队列批量导入</strong>
              <span>支持收藏夹浏览勾选与最高 50 条视频后台自动排队处理。</span>
            </div>
            <div class="benefit-item surface">
              <strong>原视频一键复核</strong>
              <span>每条结论均可点击引用锚点空降 B 站对应分 P 与时间位置。</span>
            </div>
          </div>
        </section>

        <!-- Right Form Card -->
        <section class="auth-panel surface">
          <div class="auth-panel-head">
            <h1>创建免费账号</h1>
            <p>设置用户名与登录密码，立即进入工作台</p>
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
                placeholder="3 - 50 个字符"
                size="large"
                :prefix-icon="User"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>

            <el-form-item label="登录密码">
              <el-input
                v-model.trim="form.password"
                type="password"
                show-password
                placeholder="6 - 20 个字符"
                size="large"
                :prefix-icon="Lock"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>

            <el-form-item label="确认密码">
              <el-input
                v-model.trim="form.confirmPassword"
                type="password"
                show-password
                placeholder="再次输入密码"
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
              立即注册
            </el-button>
          </el-form>

          <div class="auth-switch-row">
            <span>已经有账号？</span>
            <RouterLink to="/login" class="switch-link">直接登录</RouterLink>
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
import { RouterLink, useRouter } from "vue-router";

import BrandLogo from "../components/BrandLogo.vue";
import { useTheme } from "../composables/useTheme";
import { useAuthStore } from "../stores/auth";
import { notifyError } from "../utils/error";

const { theme, toggleTheme } = useTheme();

const router = useRouter();
const authStore = useAuthStore();

const inlineError = ref("");
const form = reactive({
  username: "",
  password: "",
  confirmPassword: "",
});

async function handleSubmit() {
  inlineError.value = "";

  if (form.username.length < 3 || form.username.length > 50) {
    inlineError.value = "用户名长度必须在 3-50 之间。";
    return;
  }
  if (form.password.length < 6 || form.password.length > 20) {
    inlineError.value = "密码长度必须在 6-20 之间。";
    return;
  }
  if (form.password !== form.confirmPassword) {
    inlineError.value = "两次输入的密码不一致。";
    return;
  }

  try {
    await authStore.register({
      username: form.username,
      password: form.password,
    });
    ElMessage.success("注册成功，请登录");
    await router.push({ name: "login" });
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
    radial-gradient(580px 300px at 85% 15%, var(--rb-blue-soft), transparent 70%),
    radial-gradient(520px 280px at 15% 85%, var(--rb-pink-soft), transparent 70%),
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

.showcase-badge {
  display: inline-block;
  padding: 4px 11px;
  border-radius: 999px;
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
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
  margin: 0 0 22px;
  font-size: 14.5px;
  line-height: 1.75;
  color: var(--rb-text-secondary);
}

.benefit-cards {
  display: grid;
  gap: 10px;
}

.benefit-item {
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.benefit-item strong {
  font-size: 13.5px;
  color: var(--rb-text);
}

.benefit-item span {
  font-size: 12.5px;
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
