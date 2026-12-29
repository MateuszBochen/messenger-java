# Messenger for Java

A message bus with asynchronous transports, workers, retries and failure handling, for plain Java and Spring Boot.

This is an **unofficial** Java port of the [Symfony Messenger](https://github.com/symfony/messenger) component. It is not affiliated with or endorsed by Symfony SAS. See [License](#license).

| Module | What it contains |
| --- | --- |
| `messenger-core` | The bus, middleware, handlers, transports, worker and console commands. Depends on Jackson and SLF4J only. |
| `messenger-spring-boot-starter` | `messenger.*` properties, and discovery of handlers and middleware among the beans. |

Requires Java 17 or later. The starter is built and tested with Spring Boot 3.3.

## Spring Boot

```xml
<dependency>
    <groupId>io.github.mateuszbochen</groupId>
    <artifactId>messenger-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

```java
@AsMessage
public record OrderPlaced(String orderId) {}

@Component
class SendConfirmation {
    @AsMessageHandler
    void on(OrderPlaced order) { /* ... */ }
}

@Service
class Orders {
    private final MessageBus bus;

    Orders(MessageBus bus) { this.bus = bus; }

    void place(String id) {
        bus.dispatch(new OrderPlaced(id), DelayStamp.delayFor(Duration.ofSeconds(10)));
    }
}
```

```yaml
messenger:
  failure-transport: failed
  transports:
    async:
      dsn: "in-memory://"
      retry-strategy: { max-retries: 3, delay: 1s, multiplier: 2 }
    failed: "in-memory://"
  routing:
    "[com.acme.OrderPlaced]": async   # the brackets are required by Spring
    "[com.acme.events.*]": async
```

Without routing, a message is handled at once, in the thread that dispatches it.

> **The included transports do not leave the process.** `in-memory://` is meant for tests and `sync://` handles messages at once. To consume messages in another process, implement `TransportFactory` for your broker or database and declare it as a bean. The bridges for Doctrine, AMQP or Redis are separate packages in Symfony, and are not ported.

### Commands

Commands run instead of the application, without a web server, and return an exit code:

```shell
java -jar app.jar messenger:consume async --limit=100 --concurrency=4
java -jar app.jar messenger:list
```

`messenger:consume`, `messenger:stop-workers`, `messenger:setup-transports`, `messenger:stats`, `messenger:show`, `messenger:failed:show`, `messenger:failed:retry`, `messenger:failed:remove` and `debug:messenger` are available. Add `--help` to any of them for its options. A worker ends its current message when the process gets a SIGTERM.

### More configuration

- `messenger.buses`: several buses, each with its own `middleware`: `validation`, `transaction`, `logging`, or the name of a bean. Middleware annotated with `@AsMessageMiddleware` are added by themselves.
- `messenger.transports.*`: `sign`, `claim-check`, `outbox`, `inbox`, `cooldown-strategy`, `rate-limiter`, `priority` and more. The Javadoc of `MessengerProperties` documents all of them.
- `DeduplicateStamp` works once there is a `LockStore` bean. `InMemoryLockStore` is only enough when the same process dispatches and handles the messages.
- `@EventListener` methods receive the events of workers, such as `WorkerMessageFailedEvent`.
- `messenger:stop-workers` signals the workers of the same machine and user. Define a shared `KeyValueStore` bean named `messengerSignalStore` to reach workers elsewhere.

## Plain Java

```java
MessageSerializer serializer = new JacksonMessageSerializer(MessageTypes.builder().build());
Transport async = new InMemoryTransport(serializer);
SendersLocator senders = new DefaultSendersLocator(
    Map.of(OrderPlaced.class.getName(), List.of("async")), ServiceLocator.of(Map.of("async", async)));

Map<String, List<HandlerDescriptor>> handlers = new HashMap<>();
for (HandlerRegistration registration : HandlerRegistration.discover(new SendConfirmation())) {
    handlers.computeIfAbsent(registration.messageType().getName(), type -> new ArrayList<>()).add(registration.descriptor());
}

MessageBus bus = new DefaultMessageBus(
    new SendMessageMiddleware(senders),
    new HandleMessageMiddleware(new DefaultHandlersLocator(handlers)));

bus.dispatch(new OrderPlaced("42"));

Worker.builder(bus).receiver("async", async).build().run(); // until stop() is called or the thread is interrupted
```

Retries and the failure transport are listeners (`SendFailedMessageForRetryListener`, `SendFailedMessageToFailureTransportListener`) to add to the `EventDispatcher` of the worker. The starter does it for you.

## Coming from Symfony

Class names are the same wherever Java allows it.

| Symfony | Here |
| --- | --- |
| `MessageBusInterface`, `MessageBus` | `MessageBus`, `DefaultMessageBus` |
| `HandleTrait` | `HandlingBus` |
| `#[AsMessage]`, `#[AsMessageHandler]`, `#[AsMessageMiddleware]` | `@AsMessage`, `@AsMessageHandler`, `@AsMessageMiddleware` |
| `BatchHandlerInterface`, `BatchHandlerTrait` | `BatchHandler`, `AbstractBatchHandler` |
| `Serializer` | `JacksonMessageSerializer` |
| `config/packages/messenger.yaml` | `messenger.*` properties |

### What works differently

- **Serialization.** `PhpSerializer` has no equivalent: Java serialization is unsafe with untrusted data. Messages are JSON, and only known classes are decoded: the ones annotated with `@AsMessage`, handled or routed by the application, or listed in `messenger.serializer.allowed-packages`.
- **Not compatible on the wire** with a PHP application, including signatures and claim checks. Use the `interop` serializer to exchange plain JSON messages.
- **Concurrency.** `--concurrency` uses threads that share the handlers, instead of processes: handlers must be thread-safe.
- **Handler results** are not sent with a message, so they are lost when it is retried.
- **`InMemoryTransport`** does not return a message again until it is acknowledged, rejected or released.
- **Memory limit** compares the heap in use after a garbage collection.
- **Claims** are never removed by `ClaimCheckSerializer`: let the store expire them.
- **Not ported:** service resetting between messages, the profiler panel, signal configuration, router context, and deprecated APIs.

## Building and releasing

```shell
mvn verify
```

To release a version to Maven Central:

1. Set the version, commit it, and push a tag named after it, such as `v0.2.0`.
2. Approve the *Release* workflow, which builds, tests, signs and uploads that version.
3. Check the deployment and publish it on [central.sonatype.com](https://central.sonatype.com/publishing/deployments). A published version can never be changed or removed.

The workflow reads the secrets `CENTRAL_USERNAME`, `CENTRAL_PASSWORD` (a user token), `GPG_PRIVATE_KEY` (ASCII-armored) and `GPG_PASSPHRASE` of the `maven-central` environment. The public GPG key must be on a key server.

`./release.sh` does the same from a computer that has Docker, GPG, and the token in `~/.m2/settings.xml`. Try it first with `--dry-run`.

## License

[MIT](LICENSE). The original code is Copyright (c) 2018-present Fabien Potencier, and the port is Copyright (c) 2026 Mateusz Bochen. Both notices must be kept in copies. "Symfony" is a trademark of Symfony SAS, used here only to tell where the code comes from. Details are in [NOTICE](NOTICE).
