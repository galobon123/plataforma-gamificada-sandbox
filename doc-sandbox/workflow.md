# Workflow

## Flujo de ramas

- `feature/*` · `fix/*` → `develop`
- `main` → `develop`
- `release/*` · `hotfix/*` → `main`

A `main` solo se llega desde `release/*` o `hotfix/*`.

1. Crear rama desde `develop`: `feature/lo-que-sea` o `fix/lo-que-sea`.
2. Abrir PR hacia `develop`.
3. Se necesita una aprobación y el merge es con merge commit.
4. Para publicar, crear `release/*` o `hotfix/*` hacia `main`.

## Reglas

- A `develop` y `main` no se pushea directo: siempre PR.
- No aceptan force-push ni se pueden borrar.
- Si algo falla, revisar Actions y el step con error.
