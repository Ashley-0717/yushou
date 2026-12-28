/**
 * 触发浏览器下载：用隐藏 <a> 点击替代 window.open。
 * 1) 异步请求后再 window.open 容易被浏览器弹窗拦截；
 * 2) downloadUrl 是短时签名链接且后端以 Content-Disposition: attachment 返回，
 *    同标签触发即可落盘，不会离开当前页面。
 */
export function triggerDownload(url: string): void {
  if (!url) return
  const a = document.createElement('a')
  a.href = url
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
}
