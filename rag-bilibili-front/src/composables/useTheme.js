import { ref, watch } from "vue";

const THEME_KEY = "rag-bilibili-theme";
const savedTheme = typeof localStorage !== "undefined" ? localStorage.getItem(THEME_KEY) : null;
const theme = ref(savedTheme === "dark" || savedTheme === "light" ? savedTheme : "light");

export function useTheme() {
  const toggleTheme = () => {
    theme.value = theme.value === "dark" ? "light" : "dark";
  };

  const setTheme = (newTheme) => {
    theme.value = newTheme === "dark" ? "dark" : "light";
  };

  watch(
    theme,
    (newTheme) => {
      if (typeof document !== "undefined") {
        document.documentElement.setAttribute("data-theme", newTheme);
        document.documentElement.classList.toggle("dark", newTheme === "dark");
      }
      if (typeof localStorage !== "undefined") {
        localStorage.setItem(THEME_KEY, newTheme);
      }
    },
    { immediate: true }
  );

  return {
    theme,
    toggleTheme,
    setTheme,
    isDark: () => theme.value === "dark",
  };
}
