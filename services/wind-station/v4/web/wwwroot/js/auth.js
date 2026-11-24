wsWhenReady(function () {
  const form = document.getElementById("auth-form");
  const note = document.getElementById("auth-error");
  const isRegister = location.pathname === "/register";
  form.addEventListener("submit", async function (ev) {
    ev.preventDefault();
    note.textContent = "";
    const data = Object.fromEntries(new FormData(form).entries());
    const r = await wsApi(isRegister ? "/api/register" : "/api/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(data),
    });
    if (r.status === 200 && r.body && r.body.token) {
      setWsToken(r.body.token);
      location.href = "/cabinet";
      return;
    }
    if (r.body && r.body.error) {
      note.textContent = r.body.error;
    } else {
      note.textContent = "сервис недоступен";
    }
  });
});
