# Crónica de Implementación: Health Checks y Comunicación con Docker

> **Nota (issue 205):** crónica histórica del worker y el ejecutor, retirados.

A lo largo de la implementación de nuestra arquitectura base (API Gateway, Worker y Ejecutor), nos encontramos con varios desafíos técnicos, especialmente a la hora de comunicar el microservicio `ejecutor` con el daemon de Docker y exponer su estado de salud. En este documento quiero documentar detalladamente cómo terminamos resolviendo esta pieza clave para que cualquier miembro del equipo entienda qué hicimos, por qué descartamos otras opciones y cómo funciona todo por debajo.

## La Arquitectura y las Restricciones

Nuestra arquitectura tiene una regla de oro: **el único microservicio con permiso para hablar con Docker es el `ejecutor`**. Ni la API ni el Worker pueden interactuar con contenedores. 
Además, por lineamientos de seguridad, no podemos exponer el daemon de Docker a través de TCP (`localhost:2375`). La comunicación debía ser estrictamente mediante sockets locales:
- `unix:///var/run/docker.sock` en entornos Unix/Linux.
- `npipe:////./pipe/docker_engine` en entornos Windows locales.

Esto fue el detonante de todo el problema que tuvimos después.

## El Problema con el Cliente de Java (y qué descartamos)

Para comunicarnos desde Java con Docker, usamos la librería `docker-java`. Por defecto, mucha documentación sugiere usar el transporte basado en Apache HttpClient v5 (`docker-java-transport-httpclient5`). 

Nosotros lo implementamos así al principio, y ahí nos chocamos contra una pared. Veíamos que la aplicación intentaba conectarse por TCP (`localhost:2375`) y nos tiraba un `Connection refused`, incluso cuando le estábamos pasando explícitamente el socket de Unix como URL. 

**¿Qué estaba pasando?**
El cliente HTTP de Apache tiene un bug conocido manejando URIs personalizadas de sockets Unix (`unix://...`). Cuando intentaba parsearlo, fallaba silenciosamente y caía en un comportamiento por defecto, intentando llegar al daemon por el puerto TCP de Windows/Linux. 

**¿Qué usamos en su lugar?**
Descartamos `httpclient5` y lo reemplazamos por `docker-java-transport-zerodep` (Zero Dependencies). Este transporte está construido nativamente para lidiar de forma transparente con sockets Unix y Named Pipes de Windows sin requerir librerías HTTP externas propensas a estos bugs. Al inyectar el `ZerodepDockerHttpClient` en nuestra configuración (`DockerConfig.java`), el problema de ruteo desapareció instantáneamente.

## El Desafío en Docker Compose (Permisos)

Al probar todo corriendo en contenedores con Docker Compose, simulando producción, nos topamos con otro error: `Permission denied` al intentar leer el `/var/run/docker.sock`.

Acá chocaron dos buenas prácticas:
1. Nuestro `ejecutor` estaba dockerizado usando una imagen **Distroless Non-Root** (`gcr.io/distroless/java21-debian12:nonroot`). Esto es brillante para la seguridad porque el contenedor corre como el usuario 65532, sin privilegios.
2. El socket del host (`/var/run/docker.sock`) que le montamos como volumen le pertenece al usuario `root`. 

Obviamente, el usuario 65532 no tiene permisos para hablar con el socket de root. 
**La solución temporal:** En el `docker-compose.yml`, le agregamos la instrucción `user: "0:0"` al servicio ejecutor. Esto lo fuerza a correr temporalmente como root solo en este entorno de Compose local, permitiéndole interactuar con el socket sin tirar errores de permisos.

## ¿Qué responde el Actuator del Ejecutor y por qué?

Implementamos un `HealthIndicator` personalizado (y Actuator) en el ejecutor para que el orquestador (o un balanceador/API Gateway) pueda saber en todo momento si el ejecutor está en condiciones de operar.

Actualmente, si hacemos un `curl http://localhost:8081/actuator/health/readiness`, podemos ver esto:

```json
{
  "status": "UP",
  "components": {
    "catalog": {
      "status": "UP",
      "details": {
        "profiles_count": 3
      }
    },
    "docker": {
      "status": "UP",
      "details": {
        "status": "reachable"
      }
    },
    "readinessState": {
      "status": "UP"
    }
  }
}
```

El endpoint verifica varias cosas internamente antes de dar el OK:
1. **Catalog (Catálogo de perfiles):** Verifica que se hayan cargado correctamente en memoria los perfiles de ejecución (por ejemplo, Java JUnit, C++, etc.). Si el catálogo de perfiles está vacío (devuelve `0`), el estado se marca como `DOWN`, lo que significa que el ejecutor arrancó pero no sabe cómo ejecutar nada.
2. **Docker:** Realiza un ping real contra el Daemon de Docker (usando el cliente zerodep que configuramos antes). Si el daemon responde, reporta `status: reachable` y `UP`. Si el motor de contenedores colapsa, no tiene permisos, o está apagado, reporta `DOWN`.

Si ALGUNO de estos componentes reporta `DOWN`, el `readinessState` general del ejecutor será `DOWN`, informándole al entorno que este ejecutor no debe recibir trabajos.

## ¿Dónde y cómo se integra esto?

Estos checks de salud (`Liveness` y `Readiness`) no están ahí sólo para consumo humano. Su uso real debe integrarse en:
- **RabbitMQ / Sistema de Colas:** Si el Readiness está en DOWN, este nodo debe dejar de consumir mensajes temporalmente.
- **Docker Swarm / Kubernetes:** En un futuro entorno de producción, Kubernetes usará este endpoint para saber si debe matar el contenedor (Liveness) o sacarlo del balanceo de carga temporalmente (Readiness).
- **API Gateway (Eureka):** Ayuda a saber si el servicio está operativo antes de rutear tráfico.

## Conclusión

El paso a `zerodep` nos salvó de lidiar con parches horribles para TCP, y la configuración de perfiles y usuarios en el compose nos permitió simular un entorno limpio y reproducirlo en cualquier máquina con un solo comando. Es fundamental recordar SIEMPRE que los entornos difieren: lo que en el IDE funciona bárbaro (porque lo ejecutamos con nuestro propio usuario), en un contenedor puede explotar por privilegios o variables de entorno.
