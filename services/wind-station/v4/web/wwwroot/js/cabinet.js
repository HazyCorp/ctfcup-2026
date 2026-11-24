wsWhenReady(function () {
  const ctxInput = document.querySelector('#context-form [name="context"]');
  const ctxNote = document.getElementById("context-note");

  async function loadContext() {
    const r = await wsApi("/api/context");
    if (r.status === 200 && r.body) {
      ctxInput.value = r.body.context || "";
      document.getElementById("p-balance").textContent = wsMoney(r.body.balance || 0);
    }
  }

  async function loadProfile() {
    const r = await wsApi("/api/observers");
    if (r.status === 200 && r.body) {
      document.getElementById("p-id").textContent = r.body.id;
      document.getElementById("p-user").textContent = r.body.username;
      document.getElementById("p-context").textContent = r.body.context;
      document.getElementById("p-city").textContent = r.body.city || "—";
      document.getElementById("p-count").textContent = r.body.observations;
    }
  }

  async function loadObservations() {
    const r = await wsApi("/api/observations");
    const tbody = document.querySelector("#obs-table tbody");
    tbody.innerHTML = "";
    if (r.status === 200 && Array.isArray(r.body)) {
      r.body.forEach(function (o) {
        const tr = document.createElement("tr");
        tr.innerHTML = "<td>" + wsEsc(o.city) + "</td><td>" + wsEsc(o.temperature)
          + "</td><td>" + wsEsc(o.wind_speed) + "</td><td>" + wsEsc(o.pressure)
          + "</td><td>" + wsEsc(o.humidity) + "</td><td>" + wsEsc(o.precipitation) + "</td>";
        tbody.appendChild(tr);
      });
    }
  }

  async function loadTickets() {
    const r = await wsApi("/api/tickets");
    const box = document.getElementById("ticket-list");
    box.innerHTML = "";
    if (r.status === 200 && Array.isArray(r.body)) {
      r.body.forEach(function (t) {
        const div = document.createElement("div");
        div.className = "ticket";
        let html = "<strong># " + wsEsc(t.id) + "</strong><p>" + wsEsc(t.text) + "</p>";
        (t.replies || []).forEach(function (rep) {
          html += "<p class=\"muted\">поддержка: " + wsEsc(rep.text) + "</p>";
        });
        div.innerHTML = html;
        box.appendChild(div);
      });
    }
  }

  document.getElementById("context-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const r = await wsApi("/api/context", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ context: ctxInput.value }),
    });
    ctxNote.textContent = r.status === 200 ? "сохранено" : ((r.body && r.body.error) || "ошибка");
    loadProfile();
  });

  document.getElementById("obs-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const data = Object.fromEntries(new FormData(ev.target).entries());
    const body = {
      city: data.city,
      temperature: parseFloat(data.temperature),
      wind_speed: parseFloat(data.wind_speed),
      pressure: parseFloat(data.pressure),
      humidity: parseFloat(data.humidity),
      precipitation: parseFloat(data.precipitation),
    };
    const r = await wsApi("/api/observations", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    document.getElementById("obs-note").textContent = r.status === 200 ? "наблюдение принято" : ((r.body && r.body.error) || "ошибка");
    if (r.status === 200) {
      ev.target.reset();
      loadObservations();
      loadProfile();
    }
  });

  async function loadTelemetry() {
    const r = await wsApi("/api/telemetry");
    const tbody = document.querySelector("#tele-table tbody");
    tbody.innerHTML = "";
    if (r.status === 200 && r.body && Array.isArray(r.body.items)) {
      r.body.items.forEach(function (t) {
        const tr = document.createElement("tr");
        tr.innerHTML = "<td>" + wsEsc(t.device) + "</td><td>" + wsEsc(t.text) + "</td>";
        tbody.appendChild(tr);
      });
    }
  }

  document.getElementById("tele-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const data = Object.fromEntries(new FormData(ev.target).entries());
    const r = await wsApi("/api/telemetry", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(data),
    });
    document.getElementById("tele-note").textContent = r.status === 200 ? "записано" : ((r.body && r.body.error) || "ошибка");
    if (r.status === 200) {
      ev.target.querySelector("[name='text']").value = "";
      loadTelemetry();
    }
  });

  document.getElementById("ticket-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const textarea = ev.target.querySelector("[name='text']");
    const r = await wsApi("/api/tickets", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: textarea.value }),
    });
    document.getElementById("ticket-note").textContent = r.status === 200 ? "заявка #" + r.body.id + " создана" : ((r.body && r.body.error) || "ошибка");
    if (r.status === 200) {
      textarea.value = "";
      loadTickets();
    }
  });

  loadContext();
  loadProfile();
  loadObservations();
  loadTelemetry();
  loadTickets();
});
