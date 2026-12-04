wsWhenReady(function () {
  if (!wsToken()) {
    location.href = "/login";
    return;
  }
  wsApi("/api/context").then(function (r) {
    if (r.status !== 200 || !r.body || !r.body.is_admin) {
      document.getElementById("admin-denied").hidden = false;
      return;
    }
    document.getElementById("admin-panel").hidden = false;
    start();
  });

  function start() {
    const tabs = document.querySelectorAll("#admin-tabs .tab");
    const loaded = {};

    tabs.forEach(function (btn) {
      btn.addEventListener("click", function () {
        tabs.forEach(function (b) { b.classList.remove("active"); });
        btn.classList.add("active");
        ["logins", "observations", "tickets", "chats"].forEach(function (name) {
          document.getElementById("tab-" + name).hidden = name !== btn.dataset.tab;
        });
        loadTab(btn.dataset.tab);
      });
    });

    function when(created) {
      return new Date((created || 0) * 1000).toLocaleString("ru-RU");
    }

    function loadTab(name) {
      if (loaded[name]) {
        return;
      }
      loaded[name] = true;
      if (name === "logins") {
        wsApi("/api/admin/logins?limit=200").then(function (r) {
          const tbody = document.querySelector("#logins-table tbody");
          tbody.innerHTML = "";
          if (r.status === 200 && Array.isArray(r.body)) {
            r.body.forEach(function (l) {
              const tr = document.createElement("tr");
              tr.innerHTML = "<td>" + wsEsc(l.username) + "</td><td>" + (l.success ? "да" : "нет")
                + "</td><td>" + wsEsc(l.ip) + "</td><td>" + wsEsc((l.user_agent || "").slice(0, 40))
                + "</td><td>" + wsEsc(when(l.created)) + "</td>";
              tbody.appendChild(tr);
            });
          }
        });
      } else if (name === "observations") {
        wsApi("/api/admin/observations").then(function (r) {
          const tbody = document.querySelector("#admin-obs-table tbody");
          tbody.innerHTML = "";
          if (r.status === 200 && Array.isArray(r.body)) {
            r.body.forEach(function (o) {
              const tr = document.createElement("tr");
              tr.innerHTML = "<td>" + wsEsc(o.username) + "</td><td>" + wsEsc(o.city) + "</td><td>"
                + wsEsc(o.temperature) + "</td><td>" + wsEsc(o.wind_speed) + "</td><td>" + wsEsc(o.pressure) + "</td>";
              tbody.appendChild(tr);
            });
          }
        });
      } else if (name === "tickets") {
        wsApi("/api/admin/tickets").then(function (r) {
          const box = document.getElementById("admin-tickets");
          box.innerHTML = "";
          if (r.status === 200 && Array.isArray(r.body)) {
            r.body.forEach(function (t) {
              const div = document.createElement("div");
              div.className = "ticket";
              let html = "<strong># " + wsEsc(t.id) + "</strong> " + wsEsc(t.username)
                + "<p>" + wsEsc(t.text) + "</p>";
              (t.replies || []).forEach(function (rep) {
                html += "<p class=\"muted\">поддержка: " + wsEsc(rep.text) + "</p>";
              });
              div.innerHTML = html;
              box.appendChild(div);
            });
          }
        });
      } else if (name === "chats") {
        wsApi("/api/admin/chat/rooms").then(function (r) {
          const ul = document.getElementById("rooms-list");
          ul.innerHTML = "";
          if (r.status === 200 && r.body && r.body.rooms) {
            r.body.rooms.forEach(function (room) {
              const li = document.createElement("li");
              li.textContent = room.id + " · " + room.user;
              li.addEventListener("click", async function () {
                const d = await wsApi("/api/admin/chat/rooms/" + encodeURIComponent(room.id));
                const msgs = document.getElementById("room-messages");
                msgs.innerHTML = "";
                if (d.status === 200 && d.body) {
                  (d.body.messages || []).forEach(function (m) {
                    const item = document.createElement("li");
                    item.innerHTML = "<strong>" + wsEsc(m.user) + "</strong><p>" + wsEsc(m.text) + "</p>";
                    msgs.appendChild(item);
                  });
                }
              });
              ul.appendChild(li);
            });
          }
        });
      }
    }

    document.getElementById("reply-form").addEventListener("submit", async function (ev) {
      ev.preventDefault();
      const id = ev.target.querySelector("[name='id']").value.trim();
      const text = ev.target.querySelector("[name='text']").value;
      const r = await wsApi("/api/tickets/" + encodeURIComponent(id) + "/reply", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ text: text }),
      });
      document.getElementById("reply-note").textContent = r.status === 200 ? "отправлено" : ((r.body && r.body.error) || "ошибка");
      if (r.status === 200) {
        loaded.tickets = false;
        loadTab("tickets");
      }
    });

    loadTab("logins");
  }
});
