# Архитектура «Обмерный эскиз» (v1)

> Исходный план, отправленный на ревью архитектуры. Решения, изменённые по итогам ревью, — в [DECISIONS.md](DECISIONS.md):
> собственный контур у каждого помещения, явные допущения углов, масштабирование по первому размеру, честная невязка,
> ревизии в БД, push-модель источников измерений, UUID.

## Модули

| Модуль | Тип | Содержимое |
|---|---|---|
| `:geometry` | чистый Kotlin/JVM (без Android) | модель документа плана, решатель размеров, привязки, невязка, хит-тесты, проёмы. Покрыт unit-тестами. kotlinx.serialization для JSON. |
| `:app` | Android (Compose M3) | Room, репозитории, ViewModel, экраны, рендер чертежа (android.graphics.Canvas), экспорт PDF/PNG/JSON, источники измерений. |

## Модель данных (мм, мировая система координат, правая, Y вверх в модели; на экране Y вниз)

```
Project  (Room-таблица): id, name, address, date(epochDay), note, createdAt, updatedAt
PlanEntity (Room-таблица): id, projectId(FK cascade), name, sortOrder, levelElevationMm,
             createdAt, updatedAt, documentJson  ← PlanDocument (версионированный JSON)

PlanDocument (schemaVersion=1)
  levelElevationMm: Double            // отметка этажа (3D)
  defaultWallHeightMm, defaultWallThicknessMm
  vertices: [Vertex(id, x, y)]        // z = levelElevationMm (план — горизонтальный срез)
  walls:    [Wall(id, startId, endId, thicknessMm, heightMm?, length: Measurement?)]
  rooms:    [Room(id, name, wallIds(упорядоч.), closed, height: Measurement?)]
  dimensions: [Dimension(id, aId, bId, kind=DIAGONAL|FREE, value: Measurement?)]
  openings: [Opening(id, wallId, type=DOOR|WINDOW|OPENING, offsetMm (от startId стены вдоль стены),
             widthMm, heightMm, sillHeightMm (отметка низа от пола), measurement-источники по полям)]
  notes:    [Note(id, x, y, text)]

Measurement(valueMm: Double, origin: MeasurementOrigin)
MeasurementOrigin(kind = MANUAL|DEVICE, deviceId?, deviceName?, timestampEpochMs)
```

- Точки = внутренние углы помещения (обмер по внутренней грани). Толщина стены рисуется наружу от контура и
  в решении размеров не участвует.
- Стены — явные сущности с id (на них ссылаются проёмы и размеры); общая точка двух помещений = одна вершина.
- Длина стены «введена», если `length != null`; иначе на чертеже показывается нарисованная длина серым с «≈».

## Решатель размеров (geometry/solver)

Нелинейные взвешенные наименьшие квадраты (Левенберг–Марквардт) по всем координатам вершин:
- длина введённой стены / размера / диагонали: `|pb − pa| − L`, вес 1000;
- сохранение углов поворота в каждой вершине контура (из текущей геометрии): `(θ − θ0)·ℓср`, вес 1;
- якорь: первая вершина каждой связной компоненты (вес 1000) и направление её первой стены (вес 10);
- слабая регуляризация к текущему положению (вес 1e-3) — снимает вырожденность для недоопределённых эскизов.
Если введённых размеров хватает для жёсткости — они выполняются (точно при согласованности); углы
лишь заполняют оставшиеся степени свободы. Две диагонали четырёхугольника — контроль.

Невязка:
- по контуру помещения (если у всех стен есть введённые длины): ход по введённым длинам с текущими
  направлениями, вектор незамыкания |Σ| в мм;
- по каждому введённому размеру после решения: Δ = фактическая − введённая; подсвечиваются |Δ| > допуска (5 мм).

## Привязки (geometry/snap)
Приоритет: существующая вершина (в радиусе R экранных px → мм) → точка на стене (проекция) →
угол 0/45/90° от предыдущей точки (допуск 6°) → сетка (шаг 100 мм, по координатам). Каждая отключаемая.

## Приложение
- MVVM: `ProjectsViewModel`, `ProjectViewModel` (планы), `EditorViewModel` (документ, undo/redo-стек снимков
  документа, автосохранение с debounce 500 мс + при уходе с экрана).
- Ручной DI: `AppContainer` в `Application`.
- Источники измерений: `interface MeasurementSource { id; displayName; kind; state: StateFlow; suspend fun measure(): MeasurementReading }`
  `ManualMeasurementSource` (ввод с клавиатуры). Дальше — `BluetoothDistoSource`/`BoschGlmSource` через `MeasurementSourceRegistry`.
- Рендер: единый `PlanRenderer` на `android.graphics.Canvas` — и экран (drawIntoCanvas), и PDF (PdfDocument), и PNG (Bitmap).
- Экспорт: PDF A4 альбом с рамкой и штампом (объект, адрес, план, дата), PNG, JSON (полный документ + метаданные);
  FileProvider + Intent.ACTION_SEND.
- UX рисования: курсор смещён над пальцем + лупа; крупные кнопки ≥56dp; собственная цифровая клавиатура
  ввода размера (крупные клавиши, работа в перчатках).
