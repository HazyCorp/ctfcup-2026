import React, { useCallback, useEffect, useState } from 'react'

const KEY = 'ws_token'

function fmt(ts) {
  return new Date(ts * 1000).toLocaleString('ru-RU')
}

async function api(path, opts = {}) {
  const headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {})
  const token = localStorage.getItem(KEY)
  if (token) headers.Authorization = 'Bearer ' + token
  const res = await fetch(path, Object.assign({}, opts, { headers }))
  let body = null
  try { body = await res.json() } catch (e) {}
  return { status: res.status, body }
}

function Login({ onLogin }) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')

  async function submit(ev) {
    ev.preventDefault()
    setError('')
    const r = await api('/api/login', {
      method: 'POST',
      body: JSON.stringify({ username: username, password: password })
    })
    if (r.status === 200 && r.body && r.body.token) {
      if (!r.body.is_admin) {
        setError('Этот аккаунт не администратор.')
        return
      }
      localStorage.setItem(KEY, r.body.token)
      await onLogin()
      return
    }
    if (r.status === 401) setError('Неверный логин или пароль.')
    else if (r.status === 422) setError('Логин — от 3 символов, пароль — от 6.')
    else setError('Бэкенд недоступен. Попробуйте позже.')
  }

  return (
    <div className="card">
      <h1>Wind Station — админка</h1>
      <form onSubmit={submit}>
        <label>
          Логин
          <input value={username} onChange={e => setUsername(e.target.value)} required autoFocus />
        </label>
        <label>
          Пароль
          <input type="password" value={password} onChange={e => setPassword(e.target.value)} required />
        </label>
        <button type="submit">Войти</button>
      </form>
      {error && <div className="err">{error}</div>}
    </div>
  )
}

function Observations({ rows }) {
  return (
    <table>
      <thead>
        <tr>
          <th>ID</th><th>Наблюдатель</th><th>Город</th><th>Когда</th>
          <th>°C</th><th>м/с</th><th>гПа</th><th>%</th><th>мм</th>
        </tr>
      </thead>
      <tbody>
        {rows.map(o => (
          <tr key={o.id}>
            <td>{o.id}</td><td>{o.username}</td><td>{o.city}</td><td>{fmt(o.created)}</td>
            <td>{o.temperature}</td><td>{o.wind_speed}</td><td>{o.pressure}</td>
            <td>{o.humidity}</td><td>{o.precipitation}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function Tickets({ rows, onReply }) {
  const [drafts, setDrafts] = useState({})

  async function reply(id, ev) {
    ev.preventDefault()
    const text = (drafts[id] || '').trim()
    if (!text) return
    await onReply(id, text)
    setDrafts(Object.assign({}, drafts, { [id]: '' }))
  }

  return (
    <table>
      <thead>
        <tr><th>ID</th><th>Наблюдатель</th><th>Когда</th><th>Заявка</th><th>Ответы</th></tr>
      </thead>
      <tbody>
        {rows.map(t => (
          <tr key={t.id}>
            <td>{t.id}</td>
            <td>{t.username}</td>
            <td>{fmt(t.created)}</td>
            <td className="text">{t.text}</td>
            <td className="text">
              {(t.replies || []).map(r => (
                <div key={r.id} className="reply">{fmt(r.created)} — {r.text}</div>
              ))}
              <form className="replyform" onSubmit={e => reply(t.id, e)}>
                <input
                  value={drafts[t.id] || ''}
                  placeholder="Ответ поддержки"
                  maxLength={4096}
                  onChange={e => setDrafts(Object.assign({}, drafts, { [t.id]: e.target.value }))}
                />
                <button type="submit">Ответить</button>
              </form>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function Chats({ rooms, open, selected }) {
  const messages = (selected && selected.messages) || []
  return (
    <div className="chats">
      <ul className="roomlist">
        {rooms.map(r => (
          <li key={r.id}>
            <button className={selected && selected.room === r.id ? 'on' : ''} onClick={() => open(r.id)}>
              {r.id} · {r.user}
            </button>
          </li>
        ))}
        {rooms.length === 0 && <li className="empty">Комнат пока нет</li>}
      </ul>
      <div className="roomview">
        {selected ? messages.map(m => (
          <div key={m.id} className="chatrow">
            <span>{fmt(m.created)}</span>
            <b>{m.user}</b>
            <span>{m.text}</span>
            {m.attachment && <span>файл {m.attachment}</span>}
          </div>
        )) : <span className="empty">Выбери комнату</span>}
      </div>
    </div>
  )
}

function Dashboard({ username, onLogout }) {
  const [tab, setTab] = useState('observations')
  const [obs, setObs] = useState([])
  const [tickets, setTickets] = useState([])
  const [rooms, setRooms] = useState([])
  const [selected, setSelected] = useState(null)
  const [error, setError] = useState('')

  const load = useCallback(async () => {
    const [o, t, c] = await Promise.all([
      api('/api/admin/observations'),
      api('/api/admin/tickets'),
      api('/api/admin/chat/rooms')
    ])
    if (o.status === 401 || t.status === 401 || c.status === 401) {
      onLogout()
      return
    }
    if (o.status !== 200 || t.status !== 200) {
      setError('Бэкенд недоступен. Попробуйте позже.')
      return
    }
    setError('')
    setObs(o.body || [])
    setTickets(t.body || [])
    if (c.status === 200 && c.body) {
      setRooms(c.body.rooms || [])
    } else {
      setRooms([])
    }
  }, [onLogout])

  useEffect(() => {
    load()
  }, [load])

  async function reply(id, text) {
    await api('/api/tickets/' + id + '/reply', {
      method: 'POST',
      body: JSON.stringify({ text: text })
    })
    load()
  }

  async function openRoom(id) {
    const r = await api('/api/admin/chat/rooms/' + encodeURIComponent(id))
    if (r.status === 200 && r.body) setSelected(r.body)
  }

  return (
    <div className="card wide">
      <div className="head">
        <h1>Wind Station — админка</h1>
        <div className="who">
          <span>{username}</span>
          <button className="ghost" onClick={onLogout}>Выйти</button>
          <button className="ghost" onClick={load}>Обновить</button>
        </div>
      </div>
      {error && <div className="err">{error}</div>}
      <div className="tabs">
        <button className={tab === 'observations' ? 'on' : ''} onClick={() => setTab('observations')}>
          Наблюдения ({obs.length})
        </button>
        <button className={tab === 'tickets' ? 'on' : ''} onClick={() => setTab('tickets')}>
          Заявки ({tickets.length})
        </button>
        <button className={tab === 'chats' ? 'on' : ''} onClick={() => setTab('chats')}>
          Чаты ({rooms.length})
        </button>
      </div>
      {tab === 'observations' && <Observations rows={obs} />}
      {tab === 'tickets' && <Tickets rows={tickets} onReply={reply} />}
      {tab === 'chats' && <Chats rooms={rooms} open={openRoom} selected={selected} />}
    </div>
  )
}

export default function App() {
  const [username, setUsername] = useState('')

  useEffect(() => {
    if (!localStorage.getItem(KEY)) return
    api('/api/context').then(r => {
      if (r.status === 200 && r.body && r.body.is_admin) setUsername(r.body.username)
      else localStorage.removeItem(KEY)
    })
  }, [])

  async function onLogin() {
    const r = await api('/api/context')
    if (r.status === 200 && r.body && r.body.is_admin) setUsername(r.body.username)
    else localStorage.removeItem(KEY)
  }

  function onLogout() {
    localStorage.removeItem(KEY)
    setUsername('')
  }

  if (!username) return <Login onLogin={onLogin} />
  return <Dashboard username={username} onLogout={onLogout} />
}
