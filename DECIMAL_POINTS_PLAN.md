# Plan: soportar puntos decimales en `points` (suites de grading)

Repo: tpi-sandbox, worktree `C:/Users/lantieri/orca/workspaces/tpi-sandbox/decimal-points-backend`, rama `feature/decimal-points` (base: `develop` @ 77315f26e).

**Orden de prioridad (no negociable):** primero que ande bien el backend, en los dos motores de ejecución (Jenkins y GitHub Actions). El front NO se toca hasta que el backend esté verificado y probado con simulacros reales, no solo tests unitarios. Nada se sube al PR hasta que todo esto esté probado y el usuario lo vea andando.

## Fase 1 — Tipo base

### `api/src/main/java/ar/edu/utn/frc/tup/p4/grading/domain/config/GradingSuite.java`
- Campo `private final Integer points;` → `private final BigDecimal points;` (agregar import `java.math.BigDecimal`).
- Los 3 constructores que reciben `final Integer newPoints` → `final BigDecimal newPoints`.
- Validación `if (points == null || points <= 0)` → `if (points == null || points.compareTo(BigDecimal.ZERO) <= 0)`. **Nunca comparar BigDecimal con `==`/`<=` directo, no compila y si compilara sería incorrecto.**
- `public Integer getPoints()` → `public BigDecimal getPoints()`.
- Revisar `equals`/`hashCode`/`toString`: `Objects.equals(points, that.points)` sigue siendo válido con BigDecimal pero OJO — `new BigDecimal("100").equals(new BigDecimal("100.00"))` es `false` (distinta escala). Si `equals` importa para algo más que logging/tests, usar `compareTo() == 0` ahí también; si no, dejar `Objects.equals` pero dejar un comentario explicando la trampa para el que lea después.

## Fase 2 — Parsing y validación (antes de tocar scoring)

### `.../domain/config/GradingYamlParser.java` (línea ~515-530, método `parsePoints()`)
- Hoy: `if (!(raw instanceof Integer points))` rechaza todo lo que no sea `Integer`.
- SnakeYAML parsea `points: 10.5` del YAML como `Double`, no `Integer`. Ampliar el `instanceof` para aceptar `Integer` o `Double`/`Float`, y convertir siempre a `BigDecimal` con `BigDecimal.valueOf(double)` (NUNCA `new BigDecimal(double)` — arrastra el error de representación binaria del double).
- Pasar el `BigDecimal` resultante al constructor de `GradingSuite` (líneas ~488, 493).
- El mensaje de error para un `points` que no es ni entero ni decimal (ej. `points: forty`) se mantiene igual.

### `.../domain/config/GradingSuiteChecker.java` (checker para `POST /grading/config/validate`, no tira excepción, acumula issues)
- `checkPoints()` (~línea 101-111): mismo cambio de `instanceof Integer` → aceptar `Integer`/`Double`, devolver `BigDecimal`.
- `record CheckedSuite(..., Integer points, ...)` (~línea 138) → `BigDecimal points`.

### `.../domain/config/GradingSuiteListChecker.java`
- `model()` (~línea 276): pasa `suite.points()` al constructor — ya cubierto por el cambio de tipo, revisar que compile.
- `checkPointsSum()` (~línea 304-316): **el punto más delicado de todo el plan.** Hoy suma con `long total` y compara `total != REQUIRED_TOTAL_POINTS`. Cambiar a sumar `BigDecimal` (`BigDecimal.ZERO` + `.add()`, o stream `.reduce`) y comparar con `.compareTo(BigDecimal.valueOf(100)) != 0`. **Nunca `!=`/`.equals()` entre BigDecimals de distinta escala** (`100` vs `100.00` no son `.equals()` pero sí `compareTo()==0`).

### `.../domain/config/GradingConfigValidator.java`
- `validatePointsTotal()` (~línea 45-51): mismo problema. Hoy `suites.stream().mapToLong(GradingSuite::getPoints).sum()`. Cambiar a sumar `BigDecimal` y comparar con `compareTo`, igual que arriba. Esta es una validación DISTINTA de la del checker (una tira excepción, la otra acumula issues) — las dos suman y comparan, las dos hay que arreglarlas igual.

## Fase 3 — Scoring (el cálculo de nota)

### `.../domain/scoring/ScoreCalculator.java`
Ya usa `BigDecimal` internamente para el cálculo (`INTERMEDIATE_SCALE`, `RoundingMode.HALF_UP`) — **no tocar esa lógica de redondeo**, solo sacar los puntos donde trunca a `int` en el camino:
- Línea ~90: `final int points = configuredSuite.getPoints() != null ? configuredSuite.getPoints() : 0;` → sacar el cast, usar `BigDecimal` directo (`configuredSuite.getPoints() != null ? configuredSuite.getPoints() : BigDecimal.ZERO`).
- Línea ~91: `BigDecimal.valueOf(points)` ya no hace falta si `points` ya es `BigDecimal`.
- `calculateEarnedPointsRaw(..., final int points, ...)` (~línea 103-104, 283-301): cambiar firma a `BigDecimal points`, sacar el `BigDecimal.valueOf(points)` interno (~línea 295).

## Fase 4 — Persistencia: NO HACE FALTA TOCAR NADA

Confirmado en el research: `GradingJobEntity` ya guarda `score_earned`/`score_max` como `BigDecimal` sobre columnas `NUMERIC` sin escala fija (la migración Flyway `V13` ya lo dejó así a propósito, comentario explícito: "SIN escala: NUMERIC(10,2) redondearía en silencio"). `grading_config` se persiste como JSONB/texto, acepta `points: 33.33` sin cambios. **No crear ninguna migración Flyway nueva para esto.**

## Fase 5 — Tests que hay que arreglar o agregar

### Arreglar (están probando el comportamiento viejo, van a fallar con el cambio si no se tocan)
- `api/src/test/java/.../GradingYamlParserTest.java`, método `decimalPointsErrorContainsSuiteAndField()` (~línea 993): hoy espera que `points: 10.5` tire excepción. **Invertir el test**: ahora debe parsear bien y el `GradingSuite` resultante debe tener `points` = `BigDecimal` con valor `10.5`. Agregar al lado un caso con `points: forty` (texto no numérico) que SIGUE siendo inválido — no tocar ese caso.

### No se rompen, pero agregar casos nuevos con decimales al lado de los existentes
- Los ~23 archivos de test en `domain/config` y `domain/scoring` que usan `points` con enteros literales (ej. `points: 25`) siguen pasando sin cambios — un entero sigue siendo un valor válido de `BigDecimal`. No hace falta tocarlos, pero:
- `GradingConfigValidatorTest` y/o `GradingSuiteListCheckerTest` (los que prueban `checkPointsSum`/`validatePointsTotal`): agregar un caso donde la suma de decimales da exactamente 100 (ej. `33.33 + 33.33 + 33.34 = 100.00`) y debe pasar, y otro donde da 99.99 o 100.01 y debe fallar — esto es justo lo que prueba que la comparación con tolerancia/`compareTo` quedó bien y no hay fuga de punto flotante.
- `ScoreCalculatorTest`: agregar al menos un caso con una suite de `points` decimal (ej. `16.5`) y confirmar que la nota ganada/máxima calculada es correcta.

### Simulacro real pedido explícitamente por el usuario — no es opcional, hacerlo antes de dar la fase backend por terminada
Correr (o agregar si no existen casos así) un escenario de punta a punta con `points` decimales a través de:
- `GitHubActionsGraderTest` (o el test de integración más cercano a un run real de ese motor) con una `GradingConfig` que tenga suites con puntos decimales, confirmando que el resultado final reportado es correcto.
- `JenkinsGraderTest` (ídem, motor Jenkins).
Si estos tests ya construyen su propio `GradingConfig`/`GradingSuite` de fixture con enteros, duplicar o parametrizar el caso con decimales. El objetivo es demostrar que **los dos motores** (no solo el parser/validator genérico) terminan en una nota correcta con `points` decimales — es lo que pidió el usuario explícitamente, no alcanza con los tests unitarios de `ScoreCalculator` solo.

## Fase 6 — Verificación antes de avisar que está listo

1. `./mvnw -pl api -am verify` (módulo completo, con Checkstyle/PMD/JaCoCo) — **0 fallas, 0 errores**. Guardar el log.
2. Confirmar a mano (no solo por los tests) que el escenario completo funciona: armar un `grading.yml` de prueba con puntos decimales que sumen 100 (ej. 3 suites: 33.33/33.33/33.34) y pasarlo por `POST /sandbox/grading/config/validate` real (si hay forma de levantar el `api` local) o al menos por el parser+validator+checker en un test manual, confirmando que no tira error.
3. NO avanzar a la Fase 7 (frontend) hasta que esto esté 100% verde y el usuario haya dado el OK después de ver el resultado.

## Fase 7 — Frontend (recién después de que el backend esté aprobado)

Repo 2026-PIV-TPI-FE, worktree a crear aparte (NO reusar el worktree de front que ya está corriendo `front-develop-demo`, para no pisar lo que está levantado ahí).

### `.../auto-grading/data-access/cards/card-validation.ts`
- `pointsError()`: sacar la rama que usa `Number.isInteger(points)` y devuelve `'notInteger'`. Dejar solo `required` (null) y `min` (`points < 1`, o el mínimo que corresponda — confirmar si el mínimo sigue siendo 1 o si ahora podría ser cualquier positivo; por las dudas dejar `≤ 0` como inválido salvo que se decida lo contrario).
- `CardPointsError` type: sacar `'notInteger'` del union.

### i18n (`es.json`, `en.json`, `pt.json`)
- Borrar la clave `autoGrading.cards.fields.pointsNotInteger` (o la ruta exacta que tenga) en las 3 locales — ya no se usa.

### `.../ui/test-card/test-card.component.html`
- El `generic-input` de "Puntos": cambiar `[step]="1"` a `[step]="0.01"`.

### `.../ui/test-card/test-card.component.ts`
- `pointsText()`: redondear a 2 decimales antes de mostrar (`Number(points.toFixed(2))`), para que un valor como `33.333333` no se vea feo en pantalla.

### `.../data-access/auto-grading.store.ts` (línea ~404, ~436)
- `if (computeTotals(store.cards()).points !== 100)`: comparación exacta con `number` (float) — **mismo problema que el backend**. Cambiar a comparación con tolerancia, ej. `Math.abs(total - 100) > 0.005`.

### `.../data-access/cards/class-distribution.ts` — `calculateEvenClassPoints()`
- Hoy reparte con `Math.floor`/resto entero a propósito. **No tocar en esta primera vuelta** — es una decisión de producto (¿"Repartir en partes iguales" debería ofrecer decimales tipo 33.33/33.33/33.34?) que el usuario no pidió resolver todavía. Dejarlo repartiendo enteros; sigue funcionando sin romperse con el resto del cambio.

### Resto de archivos (pass-through, confirmado en el research que no hace falta tocarlos)
`compile-grading-yaml.ts`, `cards.store-slice.ts`, `test-cards-section.component.ts`, `import-drawer.component.ts`, `auto-grading-page.component.ts`, `test-totals.component.ts`: todos mueven el `number` sin asumir entero, no se tocan.

## Fase 8 — Verificación del frontend

1. `npm run verify` (lint + formato + tests) en el módulo del front — 0 fallas.
2. Verificación visual real en navegador (no alcanza con tests): cargar la pantalla de auto-grading, poner puntos decimales en 2-3 pruebas que sumen 100 exacto, confirmar que no tira error de validación, que el header "100 / 100 puntos" lo reconoce, y que el YAML generado (botón "Ver YAML y cambios") muestra los decimales bien.

## Fase 9 — Gate final (no saltear)

- NADA se sube al PR (ni push a la rama remota, ni abrir el PR) hasta que el usuario vea el resultado funcionando (back + front) y dé el OK explícito.
- Recién ahí: push de la rama, local-verify publicado como status en el commit (`gh api statuses`, regla ya conocida), y PR abierto.
- Avisar en Futbol 7 solo después de que el PR esté realmente arriba, nunca antes.
