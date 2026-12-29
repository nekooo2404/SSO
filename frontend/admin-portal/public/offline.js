document.addEventListener("DOMContentLoaded", () => {
  const btn = document.getElementById("retry-btn");
  if (btn) {
    btn.addEventListener("click", () => {
      window.location.reload();
    });
  }
});
