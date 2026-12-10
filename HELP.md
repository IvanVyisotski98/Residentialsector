# Getting Started

### Веб-журнал сотрудника

Откройте корневой HTTPS-адрес сервиса Render на служебном компьютере и введите логин и пароль от Android-приложения. Журнал показывает отправленные на сервер записи вошедшего сотрудника. Доступны поиск по ФИО и адресу, фильтр по статусу помещения и просмотр карточки. После работы нажмите «Выйти».

Spring Boot раздаёт страницу и обслуживает её запросы на одном домене. Браузер получает отдельную сеансовую cookie с флагами HttpOnly, Secure и SameSite=Strict. Сервер хранит веб-сеанс в памяти и завершает его после 20 минут без запросов. Перезапуск сервера требует повторного входа. Для локального профиля dev разрешена cookie через HTTP на тестовом сервере.

### Обновление API и Android

Для запуска на Render задайте `DB_URL` (JDBC-адрес выбранной базы Neon с SSL), `DB_USER` и `DB_PASSWORD` в Environment сервиса. Для создания первого сотрудника в пустой базе задайте также `BOOTSTRAP_LOGIN` и секрет `BOOTSTRAP_PASSWORD`. После успешного входа удалите обе переменные BOOTSTRAP из настроек. Существующие учётные записи при повторном запуске сохраняются. Профиль `dev` предназначен для локального запуска с временной базой H2.

При обновлении существующей базы остановите экземпляры прежней версии API, сделайте резервную копию базы с ограниченным доступом и запустите новую версию. При старте сервер обрабатывает пользователей партиями по 50. Для каждого пользователя он сохраняет хеш PBKDF2 с индивидуальной солью и очищает прежнее поле пароля одной операцией. После прерывания следующий запуск продолжит обработку. Прежняя версия API после миграции не сможет проверить пароли.

Для локального профиля `dev` переменная `DEV_ADMIN_PASSWORD` задаёт пароль создаваемого тестового администратора. Уже существующий пароль при миграции сохраняет своё значение.

Обновляйте сервер перед Android-клиентом. Вход возвращает `token`, `fullName` и идентификатор учётной записи `userId`. После обновления клиенту со старой сохранённой сессией требуется повторный вход. Срок действия токена задаётся параметром `app.session.ttl` (по умолчанию `PT8H`). Для выхода клиент отправляет `POST /api/auth/logout` с bearer-токеном текущей сессии. Без сети приложение завершает локальную сессию, а серверный токен действует до истечения срока.

Список, поиск, статистика и удаление ограничены записями сотрудника из текущей сессии. Сервер присваивает новой записи `owner_id`. Строки со старым клиентским `user_id` сохраняются с пустым `owner_id` и скрыты от сотрудников до подтверждения авторства. При восстановлении принадлежности требуется независимое подтверждение для каждой записи. Старый Android-клиент мог передавать одно и то же значение для разных сотрудников.

Для защиты офлайн-журнала обновите и Android на рабочих устройствах. Клиент использует маршруты `/api/me/sector-logs` и `/api/me/dashboard` и хранит личные записи по идентификатору учётной записи. Прежний локальный кеш и неотправленные строки без подтверждённого владельца сохраняются в зашифрованной БД, исключаются из просмотра и очереди синхронизации.

При создании записи журнала обновлённый клиент передаёт локальный UUID в поле `clientRequestId`. Повторный запрос с тем же UUID от того же сотрудника возвращает существующую запись. Старые клиенты могут создавать записи без UUID, для них гарантия от повторного создания не действует.

### Проверка на эмуляторе

Для проверки Android на локальном API запустите сервер с профилем `dev`, переменной `DEV_ADMIN_PASSWORD` и параметрами `--server.address=127.0.0.1 --server.port=18527`. В Android-проекте соберите `gradlew.bat assembleDebug -PlocalApiPort=18527`. Для выбранного эмулятора выполните `adb -s SERIAL reverse tcp:18527 tcp:18527` и установите отладочный APK. Сборка release использует HTTPS-адрес сервиса. В профиле dev используется временная база H2.

### Reference Documentation

For further reference, please consider the following sections:

* [Official Gradle documentation](https://docs.gradle.org)
* [Spring Boot Gradle Plugin Reference Guide](https://docs.spring.io/spring-boot/4.1.0/gradle-plugin)
* [Create an OCI image](https://docs.spring.io/spring-boot/4.1.0/gradle-plugin/packaging-oci-image.html)
* [Spring Data JPA](https://docs.spring.io/spring-boot/4.1.0/reference/data/sql.html#data.sql.jpa-and-spring-data)
* [Validation](https://docs.spring.io/spring-boot/4.1.0/reference/io/validation.html)
* [Spring Web](https://docs.spring.io/spring-boot/4.1.0/reference/web/servlet.html)

### Guides

The following guides illustrate how to use some features concretely:

* [Accessing Data with JPA](https://spring.io/guides/gs/accessing-data-jpa/)
* [Validation](https://spring.io/guides/gs/validating-form-input/)
* [Building a RESTful Web Service](https://spring.io/guides/gs/rest-service/)
* [Serving Web Content with Spring MVC](https://spring.io/guides/gs/serving-web-content/)
* [Building REST services with Spring](https://spring.io/guides/tutorials/rest/)

### Additional Links

These additional references should also help you:

* [Gradle Build Scans – insights for your project's build](https://scans.gradle.com#gradle)
