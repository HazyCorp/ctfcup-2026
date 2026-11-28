import AuthForm from "../../components/AuthForm.jsx";

export const metadata = { title: "Регистрация — Wind Station" };

export default function RegisterPage() {
  return (
    <AuthForm
      mode="register"
      title="Регистрация"
      sub="Заведите аккаунт наблюдателя — свою станцию сможете добавить сразу после регистрации."
      submitLabel="Зарегистрироваться"
      switchText={<>Уже с нами? <a href="/login">Войти</a></>}
    />
  );
}
