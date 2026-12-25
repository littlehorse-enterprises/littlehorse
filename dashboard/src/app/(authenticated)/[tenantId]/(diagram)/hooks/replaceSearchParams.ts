/** Updates the URL in place. Unlike router.replace, this does not refetch the page on the server. */
export const replaceSearchParams = (update: (params: URLSearchParams) => void) => {
  const params = new URLSearchParams(window.location.search)
  update(params)
  window.history.replaceState(null, '', `?${params}`)
}
