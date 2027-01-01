import { onMounted, onUnmounted, ref, type Ref } from 'vue'

/** 响应式媒体查询（组件内用来切换列显隐、弹层形态等，断点以 CSS 像素为准）。 */
export function useMediaQuery(query: string): Ref<boolean> {
  const matches = ref(false)
  let mql: MediaQueryList | null = null

  const update = (): void => {
    if (mql) matches.value = mql.matches
  }

  onMounted(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
    mql = window.matchMedia(query)
    update()
    mql.addEventListener('change', update)
  })

  onUnmounted(() => {
    mql?.removeEventListener('change', update)
  })

  return matches
}
