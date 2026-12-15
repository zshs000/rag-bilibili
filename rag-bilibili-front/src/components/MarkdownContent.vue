<template>
  <div class="markdown-content" v-html="renderedHtml"></div>
</template>

<script setup>
import { computed } from "vue";
import { marked } from "marked";
import DOMPurify from "dompurify";
import { isTrustedBilibiliJumpUrl } from "../utils/bilibili-url";

const props = defineProps({
  content: {
    type: String,
    default: "",
  },
  sources: {
    type: Array,
    default: () => [],
  },
});

marked.setOptions({
  breaks: true,
  gfm: true,
});

const renderedHtml = computed(() => {
  if (!props.content) {
    return "";
  }
  try {
    const sourceByIndex = new Map(
      props.sources
        .filter((source) => source?.index && isTrustedBilibiliJumpUrl(source.jumpUrl))
        .map((source) => [String(source.index), source])
    );
    const rawHtml = marked.parse(props.content);
    const sanitized = DOMPurify.sanitize(rawHtml, {
      ALLOWED_TAGS: [
        "h1", "h2", "h3", "h4", "h5", "h6",
        "p", "br", "hr",
        "ul", "ol", "li",
        "a", "strong", "em", "code", "pre",
        "blockquote", "table", "thead", "tbody", "tr", "th", "td",
        "img", "span", "div",
      ],
      ALLOWED_ATTR: ["href", "src", "alt", "title", "class", "target", "rel"],
      ALLOW_DATA_ATTR: false,
    });
    const container = document.createElement("div");
    container.innerHTML = sanitized;
    linkCitationTextNodes(container, sourceByIndex);
    container.querySelectorAll("a").forEach((anchor) => {
      if (anchor.classList.contains("source-citation-link")) {
        anchor.target = "_blank";
        anchor.rel = "noopener noreferrer";
      }
    });
    return container.innerHTML;
  } catch (error) {
    console.error("Markdown解析失败:", error);
    return DOMPurify.sanitize(props.content);
  }
});

function linkCitationTextNodes(container, sourceByIndex) {
  const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT);
  const textNodes = [];
  while (walker.nextNode()) {
    const node = walker.currentNode;
    if (!node.parentElement?.closest("a, code, pre")) {
      textNodes.push(node);
    }
  }

  textNodes.forEach((textNode) => {
    const text = textNode.nodeValue || "";
    const pattern = /\[(\d+)]/g;
    let cursor = 0;
    let matched;
    const fragment = document.createDocumentFragment();
    while ((matched = pattern.exec(text)) !== null) {
      const source = sourceByIndex.get(matched[1]);
      if (!source) {
        continue;
      }
      fragment.append(document.createTextNode(text.slice(cursor, matched.index)));
      const anchor = document.createElement("a");
      anchor.href = source.jumpUrl;
      anchor.title = "点击空降原视频对应位置";
      anchor.className = "source-citation-link";
      anchor.textContent = matched[0];
      fragment.append(anchor);
      cursor = matched.index + matched[0].length;
    }
    if (cursor > 0) {
      fragment.append(document.createTextNode(text.slice(cursor)));
      textNode.replaceWith(fragment);
    }
  });
}
</script>

<style scoped>
.markdown-content {
  font-size: 14.5px;
  line-height: 1.75;
  color: var(--rb-text);
  word-wrap: break-word;
}

.markdown-content :deep(> *:first-child) {
  margin-top: 0;
}

.markdown-content :deep(> *:last-child) {
  margin-bottom: 0;
}

.markdown-content :deep(h1),
.markdown-content :deep(h2),
.markdown-content :deep(h3),
.markdown-content :deep(h4) {
  margin: 1.25em 0 0.5em;
  font-weight: 700;
  line-height: 1.35;
  color: var(--rb-text);
}

.markdown-content :deep(h1) {
  font-size: 1.35em;
  padding-bottom: 0.3em;
  border-bottom: 1px solid var(--rb-border-soft);
}

.markdown-content :deep(h2) {
  font-size: 1.2em;
  padding-bottom: 0.25em;
  border-bottom: 1px solid var(--rb-border-soft);
}

.markdown-content :deep(h3) {
  font-size: 1.08em;
}

.markdown-content :deep(p) {
  margin: 0 0 0.75em;
}

.markdown-content :deep(ul),
.markdown-content :deep(ol) {
  margin: 0 0 0.85em;
  padding-left: 1.5em;
}

.markdown-content :deep(li) {
  margin-bottom: 0.3em;
}

.markdown-content :deep(code) {
  padding: 0.15em 0.42em;
  border-radius: 5px;
  background: var(--rb-bg-subtle);
  border: 1px solid var(--rb-border-soft);
  font-family: var(--rb-font-mono);
  font-size: 0.88em;
  color: var(--rb-pink);
}

.markdown-content :deep(pre) {
  margin: 0.75em 0 1em;
  padding: 14px 16px;
  border-radius: 10px;
  background: var(--rb-bg-subtle);
  border: 1px solid var(--rb-border);
  overflow-x: auto;
}

.markdown-content :deep(pre code) {
  padding: 0;
  border: none;
  background: transparent;
  color: var(--rb-text);
  font-size: 13px;
}

.markdown-content :deep(blockquote) {
  margin: 0.75em 0 1em;
  padding: 6px 14px;
  border-left: 3px solid var(--rb-blue);
  background: var(--rb-surface-muted);
  border-radius: 0 8px 8px 0;
  color: var(--rb-text-secondary);
}

.markdown-content :deep(a) {
  color: var(--rb-blue);
  text-decoration: none;
}

.markdown-content :deep(a:hover) {
  text-decoration: underline;
}

.markdown-content :deep(.source-citation-link) {
  display: inline-flex;
  align-items: center;
  margin: 0 2px;
  padding: 0 6px;
  height: 20px;
  border-radius: 5px;
  background: var(--rb-blue-soft);
  border: 1px solid var(--rb-blue-border);
  color: var(--rb-blue);
  font-family: var(--rb-font-mono);
  font-size: 11.5px;
  font-weight: 700;
  text-decoration: none !important;
  vertical-align: baseline;
  transition: all 0.15s ease;
}

.markdown-content :deep(.source-citation-link:hover) {
  background: var(--rb-blue);
  border-color: var(--rb-blue);
  color: #ffffff;
}

.markdown-content :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 0.85em 0 1em;
  font-size: 13.5px;
}

.markdown-content :deep(th),
.markdown-content :deep(td) {
  padding: 8px 12px;
  border: 1px solid var(--rb-border);
  text-align: left;
}

.markdown-content :deep(th) {
  background: var(--rb-bg-subtle);
  font-weight: 600;
}

.markdown-content :deep(hr) {
  border: none;
  border-top: 1px solid var(--rb-border-soft);
  margin: 1.25em 0;
}
</style>
