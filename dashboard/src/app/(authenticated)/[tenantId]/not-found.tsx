// Catches `notFound()` from the tenant pages so the 404 renders inside the tenant layout (header,
// tenant selector) like it did on Next 14, instead of falling back to the bare root 404.
export default function NotFound() {
  return (
    <div className="flex min-h-[calc(100vh-10rem)] items-center justify-center">
      <h1 className="mr-5 border-r border-black/30 pr-6 text-2xl font-medium leading-[49px]">404</h1>
      <h2 className="text-sm">This page could not be found.</h2>
    </div>
  )
}
