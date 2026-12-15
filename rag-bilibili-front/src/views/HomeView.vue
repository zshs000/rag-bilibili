<template>
  <div class="landing-page">
    <!-- Sticky Top Navbar -->
    <header class="landing-nav">
      <div class="nav-inner">
        <RouterLink to="/" class="nav-brand-link">
          <BrandLogo size="md" />
        </RouterLink>

        <nav class="nav-anchors" aria-label="页面导航">
          <a href="#preview">产品演示</a>
          <a href="#features">核心特性</a>
          <a href="#workflow">工作流程</a>
          <a href="#architecture">技术底座</a>
        </nav>

        <div class="nav-cta-group">
          <button
            type="button"
            class="theme-btn"
            :title="theme === 'dark' ? '切换浅色模式' : '切换深色模式'"
            @click="toggleTheme"
          >
            <el-icon v-if="theme === 'dark'"><Sunny /></el-icon>
            <el-icon v-else><Moon /></el-icon>
          </button>
          <RouterLink to="/login" class="nav-login-btn">登录</RouterLink>
          <RouterLink to="/register" class="nav-primary-btn">免费开始</RouterLink>
        </div>
      </div>
    </header>

    <!-- Hero Section -->
    <section class="hero-section">
      <div class="hero-grid-bg" aria-hidden="true" />
      <div class="hero-container">
        <div class="hero-pill">
          <span class="pill-tag">RAG × Bilibili</span>
          <span>专为 B 站长视频学习、技术教程与知识沉淀打造</span>
        </div>

        <h1 class="hero-heading">
          告别“收藏即吃灰”<br />
          把 B 站视频变成<span class="accent-highlight">可追问、可空降溯源</span>的知识库
        </h1>

        <p class="hero-lead">
          支持输入 BV 链接、多行批量任务或直接浏览你的 B 站收藏夹与 UP 主空间。自动完成字幕清洗、语义切片与向量入库；每一次 AI 回答都附带精确到秒的原视频跳转锚点。
        </p>

        <div class="hero-buttons">
          <RouterLink to="/register" class="cta-btn primary">
            <span>立即构建知识库</span>
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
              <path d="M3.5 8H12.5M12.5 8L8.5 4M12.5 8L8.5 12" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </RouterLink>
          <RouterLink to="/login" class="cta-btn secondary">
            进入工作台
          </RouterLink>
        </div>

        <div class="hero-metrics">
          <div class="metric-chip">
            <strong>毫秒级时间戳</strong>
            <span>点击 [1] 直达 B 站对应分 P 与秒数</span>
          </div>
          <span class="metric-sep" />
          <div class="metric-chip">
            <strong>3 种导入通道</strong>
            <span>单链接 · 50 条并发批处理 · 收藏夹勾选</span>
          </div>
          <span class="metric-sep" />
          <div class="metric-chip">
            <strong>双检索模式</strong>
            <span>单视频深度精读 & 跨视频横向对比</span>
          </div>
        </div>
      </div>
    </section>

    <!-- Interactive Product Showcase -->
    <section id="preview" class="showcase-section">
      <div class="section-container">
        <div class="showcase-tabs" role="tablist" aria-label="产品演示场景">
          <button
            v-for="tab in demoTabs"
            :key="tab.key"
            type="button"
            role="tab"
            class="showcase-tab-btn"
            :class="{ active: activeDemoKey === tab.key }"
            :aria-selected="activeDemoKey === tab.key"
            @click="activeDemoKey = tab.key"
          >
            <span class="tab-code">{{ tab.code }}</span>
            <span>{{ tab.label }}</span>
          </button>
        </div>

        <div class="mockup-window">
          <div class="mockup-titlebar">
            <div class="window-dots">
              <span class="dot red" />
              <span class="dot yellow" />
              <span class="dot green" />
            </div>
            <div class="window-address">
              rag-bilibili.workspace / {{ currentDemo.routeLabel }}
            </div>
            <div class="window-tag">{{ currentDemo.modeBadge }}</div>
          </div>

          <div class="mockup-body">
            <!-- Left Mini Sidebar -->
            <aside class="mockup-sidebar">
              <div class="mockup-sidebar-group">
                <div class="mockup-group-label">已入库视频源</div>
                <div
                  v-for="video in demoVideos"
                  :key="video.bvid"
                  class="mockup-video-item"
                  :class="{ selected: video.highlight && activeDemoKey !== 'all' }"
                >
                  <span class="bvid-tag">{{ video.bvid }}</span>
                  <span class="video-name">{{ video.title }}</span>
                  <span class="chunk-badge">{{ video.chunks }} 片</span>
                </div>
              </div>

              <div class="mockup-sidebar-group">
                <div class="mockup-group-label">检索隔离策略</div>
                <div class="mockup-policy-box">
                  <div class="policy-row">
                    <span>向量库</span>
                    <code>DashVector</code>
                  </div>
                  <div class="policy-row">
                    <span>过滤条件</span>
                    <code>{{ currentDemo.filterExpr }}</code>
                  </div>
                </div>
              </div>
            </aside>

            <!-- Right Interactive Workspace Stage -->
            <div class="mockup-stage">
              <div class="stage-question">
                <span class="q-avatar">问</span>
                <div class="q-bubble">{{ currentDemo.question }}</div>
              </div>

              <div class="stage-answer">
                <div class="a-header">
                  <span class="a-badge">AI 检索增强回答</span>
                  <span class="a-latency">{{ currentDemo.meta }}</span>
                </div>

                <div class="a-points">
                  <div v-for="(point, idx) in currentDemo.points" :key="idx" class="a-point-row">
                    <span class="point-num">{{ idx + 1 }}.</span>
                    <p>
                      <strong>{{ point.title }}：</strong>{{ point.body }}
                      <span class="inline-cite">[{{ point.cite }}]</span>
                    </p>
                  </div>
                </div>

                <div class="stage-sources">
                  <div class="stage-sources-label">原视频空降引用（点击直达对应帧）</div>
                  <div class="stage-source-grid">
                    <div
                      v-for="src in currentDemo.sources"
                      :key="src.index"
                      class="stage-source-card"
                    >
                      <div class="src-top">
                        <span class="src-idx">[{{ src.index }}]</span>
                        <span class="src-time">{{ src.position }}</span>
                      </div>
                      <strong class="src-title">{{ src.videoTitle }}</strong>
                      <p class="src-snippet">{{ src.snippet }}</p>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- Bento Grid Features -->
    <section id="features" class="features-section">
      <div class="section-container">
        <div class="section-head">
          <span class="section-kicker">CORE CAPABILITIES</span>
          <h2>不只是字幕总结，而是真正可检索的视频第二大脑</h2>
          <p>围绕 B 站学习与资料调研的真实痛点设计，从采集、清洗、检索到溯源闭环打通。</p>
        </div>

        <div class="bento-grid">
          <article class="bento-card span-wide">
            <div class="bento-icon blue">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <circle cx="12" cy="12" r="9" />
                <polygon points="10,8 16,12 10,16" fill="currentColor" stroke="none" />
              </svg>
            </div>
            <div class="bento-tag">空降溯源</div>
            <h3>毫秒级时间戳引用，拒绝 AI 幻觉</h3>
            <p>
              底层保留每个字幕切片的 <code>pageNumber</code> 与起止毫秒时间戳。回答中的 <code>[1]</code> 标记与底部来源卡片可直接跳转到 B 站对应分 P 与精确秒数，真假一验便知。
            </p>
          </article>

          <article class="bento-card">
            <div class="bento-icon pink">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M4 6h16M4 12h16M4 18h10" stroke-linecap="round" />
              </svg>
            </div>
            <div class="bento-tag">灵活采集</div>
            <h3>收藏夹 & UP 主空间直接勾选</h3>
            <p>
              除了单条 BV 链接与 50 条并发批量导入，还可直接拉取个人收藏夹或指定 UP 主投稿列表，可视化勾选一键入库。
            </p>
          </article>

          <article class="bento-card">
            <div class="bento-icon blue">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
                <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
              </svg>
            </div>
            <div class="bento-tag">双域检索</div>
            <h3>单视频精读 + 全库综合对比</h3>
            <p>
              既可以针对长达数小时的单一公开课抽丝剥茧，也可以开启全视频会话，横向对比多位 UP 主对同一技术方案的不同见解。
            </p>
          </article>

          <article class="bento-card">
            <div class="bento-icon pink">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M13 2L3 14h9l-1 8 10-12h-9l1-8z" stroke-linejoin="round" />
              </svg>
            </div>
            <div class="bento-tag">流式交互</div>
            <h3>SSE 实时流式输出与多轮记忆</h3>
            <p>
              基于服务端事件流（<code>start / content / end</code>）实时渲染 Markdown、代码高亮与表格，支持随时中断与上下文追问。
            </p>
          </article>

          <article class="bento-card span-wide">
            <div class="bento-icon blue">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <rect x="3" y="11" width="18" height="10" rx="2" />
                <path d="M7 11V7a5 5 0 0110 0v4" />
              </svg>
            </div>
            <div class="bento-tag">隐私与一致性</div>
            <h3>凭证零前端落盘，多租户向量严格隔离</h3>
            <p>
              B 站 Cookie 凭证不写入浏览器存储，后台加密暂存 30 分钟，批次成功后立即清除；每个用户的视频、会话与向量按 <code>user_id</code> 物理过滤，删除视频自动级联清理向量与关联会话。
            </p>
          </article>
        </div>
      </div>
    </section>

    <!-- 3-Step Workflow -->
    <section id="workflow" class="workflow-section">
      <div class="section-container">
        <div class="section-head">
          <span class="section-kicker">HOW IT WORKS</span>
          <h2>三步把几十分钟的视频浓缩成精准答案</h2>
        </div>

        <div class="workflow-steps">
          <div class="workflow-card">
            <div class="step-badge">STEP 01</div>
            <h3>导入或勾选 B 站视频</h3>
            <p>粘贴单个/多个 BV 号，或直接浏览你的 B 站收藏夹勾选目标教程与访谈视频，后台异步队列自动拉取结构化字幕。</p>
          </div>

          <div class="workflow-card">
            <div class="step-badge">STEP 02</div>
            <h3>字幕去噪与向量化索引</h3>
            <p>系统自动清洗口语废词、按语义窗口智能切片，写入 DashVector 向量检索引擎并保留分 P 与时间戳元数据。</p>
          </div>

          <div class="workflow-card">
            <div class="step-badge">STEP 03</div>
            <h3>多轮追问与一键空降复核</h3>
            <p>在工作台随时新建“单视频”或“全库”对话，流式获取结构化解答，点击引用标号瞬间回到原视频关键画面。</p>
          </div>
        </div>
      </div>
    </section>

    <!-- Architecture & CTA -->
    <section id="architecture" class="cta-banner-section">
      <div class="section-container">
        <div class="tech-strip">
          <span class="tech-label">驱动引擎</span>
          <div class="tech-pills">
            <span>Spring Boot 3.2</span>
            <span>Spring AI</span>
            <span>DashVector 向量数据库</span>
            <span>Sa-Token 鉴权隔离</span>
            <span>Vue 3 + Vite</span>
            <span>SSE 流式协议</span>
          </div>
        </div>

        <div class="cta-box">
          <div class="cta-copy">
            <h2>准备好唤醒你收藏夹里的知识资产了吗？</h2>
            <p>30 秒注册独立工作空间，立即导入第一支 B 站视频开始深度问答。</p>
          </div>
          <div class="cta-buttons">
            <RouterLink to="/register" class="cta-btn primary">免费注册账号</RouterLink>
            <RouterLink to="/login" class="cta-btn secondary">已有账号登录</RouterLink>
          </div>
        </div>
      </div>
    </section>

    <!-- Footer -->
    <footer class="landing-footer">
      <div class="section-container footer-row">
        <div class="footer-left">
          <BrandLogo size="sm" />
          <span class="footer-divider">·</span>
          <span class="footer-note">基于检索增强生成（RAG）的 B 站视频知识管理工作台</span>
        </div>
        <div class="footer-right">
          <RouterLink to="/login">登录工作台</RouterLink>
          <RouterLink to="/register">注册账号</RouterLink>
        </div>
      </div>
    </footer>
  </div>
</template>

<script setup>
import { Moon, Sunny } from "@element-plus/icons-vue";
import { computed, ref } from "vue";
import { RouterLink } from "vue-router";

import BrandLogo from "../components/BrandLogo.vue";
import { useTheme } from "../composables/useTheme";

const { theme, toggleTheme } = useTheme();

const demoVideos = [
  { bvid: "BV1DCfsBKExV", title: "Spring AI Alibaba 入门与 RAG 架构实战", chunks: 48, highlight: true },
  { bvid: "BV1sa4y1K7un", title: "DashVector 向量过滤检索与数据一致性设计", chunks: 36, highlight: false },
  { bvid: "BV1qA411M7zk", title: "SSE 流式问答与引用时间戳对齐方案", chunks: 29, highlight: false },
];

const demoTabs = [
  { key: "single", code: "01", label: "单视频深度精读" },
  { key: "all", code: "02", label: "跨视频全库对比" },
  { key: "cite", code: "03", label: "时间戳空降核验" },
];

const demoScenarios = {
  single: {
    routeLabel: "chat / single-video",
    modeBadge: "单视频模式 · BV1DCfsBKExV",
    filterExpr: "user_id = 101 AND bvid = 'BV1DCfsBKExV'",
    question: "这个视频里讲的字幕分片策略是什么？为什么要保留时间戳？",
    meta: "命中 4 个高相关片段 · 流式输出",
    points: [
      {
        title: "按语义与时长双阈值合并",
        body: "原始逐句字幕过于细碎，系统按语义窗口合并相邻短句，避免上下文断裂导致向量召回失真。",
        cite: 1,
      },
      {
        title: "保留起止毫秒偏移用于精准回跳",
        body: "每个 Chunk 独立记录 startTimeMs 与 endTimeMs，在生成引用时拼接带 t 参数的 B 站原视频链接。",
        cite: 2,
      },
    ],
    sources: [
      {
        index: 1,
        position: "P1 · 06:14–07:02",
        videoTitle: "Spring AI Alibaba 入门与 RAG 架构实战",
        snippet: "“如果直接把单条 2 秒字幕向量化，语义信息太薄，所以我们做滑动聚合分片……”",
      },
      {
        index: 2,
        position: "P1 · 14:28–15:09",
        videoTitle: "Spring AI Alibaba 入门与 RAG 架构实战",
        snippet: "“把分 P 号和毫秒时间戳写进元数据，前端就能一键空降回视频原处核对上下文。”",
      },
    ],
  },
  all: {
    routeLabel: "chat / all-videos",
    modeBadge: "全库检索模式 · 跨 3 个视频",
    filterExpr: "user_id = 101",
    question: "综合我导入的所有视频，删除一条已导入视频时需要联动清理哪些数据？",
    meta: "跨 2 个视频命中 5 个片段 · 综合归纳",
    points: [
      {
        title: "关系型主表与分片明细清理",
        body: "首先校验视频归属权限，随后清理 MySQL 中的视频主记录、字幕分片与向量 ID 映射记录。",
        cite: 1,
      },
      {
        title: "DashVector 向量与单视频会话级联移除",
        body: "同步调用向量库按映射 ID 删除对应 Embedding，并清理绑定该视频的单视频会话，防止脏检索。",
        cite: 2,
      },
    ],
    sources: [
      {
        index: 1,
        position: "P1 · 09:40–10:25",
        videoTitle: "DashVector 向量过滤检索与数据一致性设计",
        snippet: "“删除链路必须保证 MySQL 分片记录与远端向量索引同步清理，避免幽灵召回……”",
      },
      {
        index: 2,
        position: "P2 · 03:12–03:55",
        videoTitle: "Spring AI Alibaba 入门与 RAG 架构实战",
        snippet: "“关联该视频的 SINGLE_VIDEO 会话及历史消息也会联动移除，保持工作区干净。”",
      },
    ],
  },
  cite: {
    routeLabel: "chat / citation-jump",
    modeBadge: "可信溯源 · 防外链注入校验",
    filterExpr: "trusted host = bilibili.com",
    question: "SSE 流式对话如果中途网络断开或手动点停止，前端怎么保证消息状态不乱？",
    meta: "命中 3 个核心实现片段 · 附源码定位",
    points: [
      {
        title: "严格校验 end 结束帧",
        body: "未收到真实 end 事件绝不误报完成，保留已流式输出的半截文本并提示用户可刷新恢复。",
        cite: 1,
      },
      {
        title: "AbortController 与请求代数隔离",
        body: "用户点击停止生成后立即丢弃迟到的流回调，杜绝旧请求的残余增量污染下一轮新提问。",
        cite: 2,
      },
    ],
    sources: [
      {
        index: 1,
        position: "P1 · 11:05–11:52",
        videoTitle: "SSE 流式问答与引用时间戳对齐方案",
        snippet: "“连接静默关闭不等于回答完成，前端必须以收到服务端 end 事件作为唯一完成判据……”",
      },
      {
        index: 2,
        position: "P1 · 16:30–17:18",
        videoTitle: "SSE 流式问答与引用时间戳对齐方案",
        snippet: "“在 end 帧下发经过校验的 bilibili.com 跳转地址，前端将 [1] 渲染为安全空降链接。”",
      },
    ],
  },
};

const activeDemoKey = ref("single");
const currentDemo = computed(() => demoScenarios[activeDemoKey.value]);
</script>

<style scoped>
.landing-page {
  min-height: 100vh;
  background: var(--rb-bg);
  color: var(--rb-text);
}

.section-container {
  max-width: 1180px;
  margin: 0 auto;
  padding: 0 24px;
}

/* Navbar */
.landing-nav {
  position: sticky;
  top: 0;
  z-index: 50;
  background: var(--rb-header-bg);
  backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--rb-border-soft);
}

.nav-inner {
  max-width: 1180px;
  margin: 0 auto;
  height: 64px;
  padding: 0 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}

.nav-anchors {
  display: flex;
  align-items: center;
  gap: 28px;
}

.nav-anchors a {
  font-size: 14px;
  font-weight: 500;
  color: var(--rb-text-secondary);
  transition: color 0.15s ease;
}

.nav-anchors a:hover {
  color: var(--rb-blue);
}

.nav-cta-group {
  display: flex;
  align-items: center;
  gap: 10px;
}

.theme-btn {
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

.theme-btn:hover {
  border-color: var(--rb-blue-border);
  color: var(--rb-blue);
}

.nav-login-btn {
  height: 36px;
  padding: 0 14px;
  display: inline-flex;
  align-items: center;
  border-radius: 8px;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--rb-text);
  transition: background-color 0.15s ease;
}

.nav-login-btn:hover {
  background: var(--rb-surface-hover);
}

.nav-primary-btn {
  height: 36px;
  padding: 0 16px;
  display: inline-flex;
  align-items: center;
  border-radius: 8px;
  background: var(--rb-blue);
  color: #ffffff;
  font-size: 13.5px;
  font-weight: 600;
  box-shadow: 0 2px 8px rgba(0, 174, 236, 0.24);
  transition: background-color 0.15s ease, transform 0.15s ease;
}

.nav-primary-btn:hover {
  background: var(--rb-blue-hover);
  transform: translateY(-1px);
}

/* Hero */
.hero-section {
  position: relative;
  padding: 76px 24px 48px;
  overflow: hidden;
  background:
    radial-gradient(640px 320px at 22% 0%, var(--rb-blue-soft), transparent 70%),
    radial-gradient(560px 280px at 78% 8%, var(--rb-pink-soft), transparent 70%);
}

.hero-grid-bg {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(to right, var(--rb-border-soft) 1px, transparent 1px),
    linear-gradient(to bottom, var(--rb-border-soft) 1px, transparent 1px);
  background-size: 48px 48px;
  mask-image: radial-gradient(ellipse 75% 65% at 50% 25%, #000 30%, transparent 100%);
  opacity: 0.65;
}

.hero-container {
  position: relative;
  z-index: 1;
  max-width: 880px;
  margin: 0 auto;
  text-align: center;
}

.hero-pill {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 5px 14px 5px 6px;
  border-radius: 999px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-xs);
  font-size: 12.5px;
  color: var(--rb-text-secondary);
}

.pill-tag {
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
  font-weight: 700;
  font-size: 11.5px;
}

.hero-heading {
  margin: 24px 0 18px;
  font-size: clamp(2.1rem, 4.4vw, 3.35rem);
  font-weight: 800;
  line-height: 1.18;
  letter-spacing: -0.03em;
  color: var(--rb-text);
}

.accent-highlight {
  background: linear-gradient(95deg, var(--rb-blue) 0%, #0095d9 52%, var(--rb-pink) 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

.hero-lead {
  max-width: 680px;
  margin: 0 auto 30px;
  font-size: 16px;
  line-height: 1.75;
  color: var(--rb-text-secondary);
}

.hero-buttons {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  flex-wrap: wrap;
}

.cta-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  height: 46px;
  padding: 0 24px;
  border-radius: 10px;
  font-size: 15px;
  font-weight: 600;
  transition: all 0.16s ease;
}

.cta-btn.primary {
  background: var(--rb-blue);
  color: #ffffff;
  box-shadow: 0 6px 20px rgba(0, 174, 236, 0.26);
}

.cta-btn.primary:hover {
  background: var(--rb-blue-hover);
  transform: translateY(-1px);
}

.cta-btn.secondary {
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  color: var(--rb-text);
}

.cta-btn.secondary:hover {
  border-color: var(--rb-blue-border);
  color: var(--rb-blue);
}

.hero-metrics {
  margin-top: 38px;
  padding-top: 24px;
  border-top: 1px solid var(--rb-border-soft);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 24px;
  flex-wrap: wrap;
}

.metric-chip {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.metric-chip strong {
  font-size: 14px;
  font-weight: 700;
  color: var(--rb-text);
}

.metric-chip span {
  font-size: 12px;
  color: var(--rb-text-muted);
}

.metric-sep {
  width: 1px;
  height: 28px;
  background: var(--rb-border);
}

/* Interactive Product Showcase */
.showcase-section {
  padding: 12px 0 80px;
}

.showcase-tabs {
  display: flex;
  justify-content: center;
  gap: 8px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}

.showcase-tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  padding: 0 16px;
  border-radius: 999px;
  border: 1px solid var(--rb-border);
  background: var(--rb-surface);
  color: var(--rb-text-secondary);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.16s ease;
}

.showcase-tab-btn:hover {
  border-color: var(--rb-blue-border);
  color: var(--rb-text);
}

.showcase-tab-btn.active {
  background: var(--rb-blue);
  border-color: var(--rb-blue);
  color: #ffffff;
  box-shadow: 0 4px 14px rgba(0, 174, 236, 0.24);
}

.tab-code {
  font-family: var(--rb-font-mono);
  font-size: 11px;
  opacity: 0.8;
}

.mockup-window {
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  border-radius: 16px;
  box-shadow: var(--rb-shadow-lg);
  overflow: hidden;
}

.mockup-titlebar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 11px 18px;
  background: var(--rb-surface-muted);
  border-bottom: 1px solid var(--rb-border-soft);
}

.window-dots {
  display: flex;
  gap: 7px;
}

.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
}
.dot.red { background: #ff5f57; }
.dot.yellow { background: #febc2e; }
.dot.green { background: #28c840; }

.window-address {
  font-family: var(--rb-font-mono);
  font-size: 12px;
  color: var(--rb-text-muted);
}

.window-tag {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-size: 11.5px;
  font-weight: 600;
}

.mockup-body {
  display: grid;
  grid-template-columns: 290px minmax(0, 1fr);
  min-height: 400px;
}

.mockup-sidebar {
  padding: 18px;
  background: var(--rb-bg-subtle);
  border-right: 1px solid var(--rb-border-soft);
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 18px;
}

.mockup-group-label {
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.05em;
  color: var(--rb-text-muted);
  text-transform: uppercase;
  margin-bottom: 10px;
}

.mockup-video-item {
  padding: 10px 11px;
  border-radius: 9px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border-soft);
  margin-bottom: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.mockup-video-item.selected {
  border-color: var(--rb-blue-border);
  box-shadow: 0 0 0 2px var(--rb-blue-soft);
}

.bvid-tag {
  font-family: var(--rb-font-mono);
  font-size: 11px;
  color: var(--rb-blue);
  font-weight: 600;
}

.video-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--rb-text);
  line-height: 1.4;
}

.chunk-badge {
  font-size: 11px;
  color: var(--rb-text-muted);
}

.mockup-policy-box {
  padding: 12px;
  border-radius: 9px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border-soft);
  display: grid;
  gap: 6px;
  font-size: 12px;
}

.policy-row {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  color: var(--rb-text-secondary);
}

.policy-row code {
  font-family: var(--rb-font-mono);
  font-size: 11px;
  color: var(--rb-pink);
}

.mockup-stage {
  padding: 24px 28px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.stage-question {
  display: flex;
  align-items: flex-start;
  justify-content: flex-end;
  gap: 10px;
}

.q-avatar {
  order: 2;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: var(--rb-blue);
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  flex-shrink: 0;
}

.q-bubble {
  max-width: 82%;
  padding: 11px 16px;
  border-radius: 14px 4px 14px 14px;
  background: var(--rb-blue-soft);
  border: 1px solid var(--rb-blue-border);
  color: var(--rb-text);
  font-size: 14px;
  font-weight: 500;
}

.stage-answer {
  padding: 18px 20px;
  border-radius: 12px;
  background: var(--rb-surface-muted);
  border: 1px solid var(--rb-border-soft);
}

.a-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.a-badge {
  font-size: 12px;
  font-weight: 700;
  color: var(--rb-blue);
}

.a-latency {
  font-size: 11.5px;
  color: var(--rb-text-muted);
}

.a-points {
  display: grid;
  gap: 10px;
}

.a-point-row {
  display: flex;
  gap: 8px;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--rb-text);
}

.a-point-row p {
  margin: 0;
}

.point-num {
  font-weight: 700;
  color: var(--rb-blue);
}

.inline-cite {
  display: inline-block;
  margin-left: 4px;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-family: var(--rb-font-mono);
  font-size: 11.5px;
  font-weight: 700;
}

.stage-sources {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--rb-border-soft);
}

.stage-sources-label {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--rb-text-muted);
  margin-bottom: 10px;
}

.stage-source-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.stage-source-card {
  padding: 11px 13px;
  border-radius: 9px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  transition: border-color 0.15s ease;
}

.stage-source-card:hover {
  border-color: var(--rb-blue);
}

.src-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
}

.src-idx {
  font-family: var(--rb-font-mono);
  font-size: 12px;
  font-weight: 700;
  color: var(--rb-blue);
}

.src-time {
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
  font-family: var(--rb-font-mono);
  font-size: 11px;
  font-weight: 600;
}

.src-title {
  display: block;
  font-size: 12.5px;
  color: var(--rb-text);
  margin-bottom: 4px;
}

.src-snippet {
  margin: 0;
  font-size: 12px;
  color: var(--rb-text-secondary);
  line-height: 1.5;
}

/* Bento Features */
.features-section {
  padding: 72px 0;
  border-top: 1px solid var(--rb-border-soft);
}

.section-head {
  max-width: 680px;
  margin: 0 auto 44px;
  text-align: center;
}

.section-kicker {
  display: inline-block;
  font-family: var(--rb-font-mono);
  font-size: 11.5px;
  font-weight: 700;
  letter-spacing: 0.1em;
  color: var(--rb-blue);
  margin-bottom: 8px;
}

.section-head h2 {
  margin: 0 0 12px;
  font-size: clamp(1.6rem, 2.8vw, 2.2rem);
  font-weight: 750;
  letter-spacing: -0.02em;
}

.section-head p {
  margin: 0;
  font-size: 15px;
  color: var(--rb-text-secondary);
  line-height: 1.7;
}

.bento-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.bento-card {
  padding: 24px;
  border-radius: 14px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-xs);
  transition: border-color 0.18s ease, transform 0.18s ease, box-shadow 0.18s ease;
}

.bento-card:hover {
  border-color: var(--rb-blue-border);
  transform: translateY(-2px);
  box-shadow: var(--rb-shadow-sm);
}

.bento-card.span-wide {
  grid-column: span 2;
}

.bento-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  margin-bottom: 16px;
}

.bento-icon svg {
  width: 20px;
  height: 20px;
}

.bento-icon.blue {
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
}

.bento-icon.pink {
  background: var(--rb-pink-soft);
  color: var(--rb-pink);
}

.bento-tag {
  display: inline-block;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--rb-text-muted);
  margin-bottom: 6px;
}

.bento-card h3 {
  margin: 0 0 10px;
  font-size: 17px;
  font-weight: 700;
  color: var(--rb-text);
}

.bento-card p {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.7;
  color: var(--rb-text-secondary);
}

.bento-card code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--rb-bg-subtle);
  font-family: var(--rb-font-mono);
  font-size: 12px;
  color: var(--rb-blue);
}

/* Workflow */
.workflow-section {
  padding: 72px 0;
  background: var(--rb-surface);
  border-top: 1px solid var(--rb-border-soft);
  border-bottom: 1px solid var(--rb-border-soft);
}

.workflow-steps {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
}

.workflow-card {
  padding: 24px;
  border-radius: 14px;
  background: var(--rb-bg);
  border: 1px solid var(--rb-border);
}

.step-badge {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-family: var(--rb-font-mono);
  font-size: 11.5px;
  font-weight: 700;
  margin-bottom: 14px;
}

.workflow-card h3 {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 700;
}

.workflow-card p {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.68;
  color: var(--rb-text-secondary);
}

/* CTA & Tech Strip */
.cta-banner-section {
  padding: 64px 0 76px;
}

.tech-strip {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 44px;
}

.tech-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--rb-text-muted);
  text-transform: uppercase;
  letter-spacing: 0.06em;
}

.tech-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tech-pills span {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--rb-text-secondary);
}

.cta-box {
  padding: 38px 42px;
  border-radius: 18px;
  background:
    radial-gradient(480px 220px at 95% 10%, var(--rb-pink-soft), transparent 70%),
    radial-gradient(520px 260px at 5% 90%, var(--rb-blue-soft), transparent 70%),
    var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-md);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  flex-wrap: wrap;
}

.cta-copy h2 {
  margin: 0 0 8px;
  font-size: 22px;
  font-weight: 750;
}

.cta-copy p {
  margin: 0;
  font-size: 14px;
  color: var(--rb-text-secondary);
}

.cta-buttons {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

/* Footer */
.landing-footer {
  padding: 24px 0;
  border-top: 1px solid var(--rb-border);
  background: var(--rb-surface);
}

.footer-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.footer-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.footer-divider {
  color: var(--rb-border-strong);
}

.footer-note {
  font-size: 12.5px;
  color: var(--rb-text-muted);
}

.footer-right {
  display: flex;
  gap: 20px;
  font-size: 13px;
  color: var(--rb-text-secondary);
}

.footer-right a:hover {
  color: var(--rb-blue);
}

@media (max-width: 960px) {
  .nav-anchors {
    display: none;
  }

  .mockup-body {
    grid-template-columns: 1fr;
  }

  .mockup-sidebar {
    border-right: none;
    border-bottom: 1px solid var(--rb-border-soft);
  }

  .stage-source-grid,
  .bento-grid,
  .workflow-steps {
    grid-template-columns: 1fr;
  }

  .bento-card.span-wide {
    grid-column: span 1;
  }

  .metric-sep {
    display: none;
  }
}
</style>
