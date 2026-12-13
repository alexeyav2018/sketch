package ru.obmer.sketch

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.obmer.sketch.data.PlanSummary
import ru.obmer.sketch.data.ProjectEntity
import ru.obmer.sketch.data.ProjectWithCount
import ru.obmer.sketch.ui.projects.ProjectActions
import ru.obmer.sketch.ui.projects.ProjectScreen
import ru.obmer.sketch.ui.projects.ProjectsActions
import ru.obmer.sketch.ui.projects.ProjectsScreen
import ru.obmer.sketch.ui.theme.ObmerTheme
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class ScreensScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val day = LocalDate.of(2026, 12, 13).toEpochDay()
    private val noop = ProjectsActions({}, { _, _, _, _ -> }, { _, _, _, _, _ -> }, {}, {})

    @Test
    fun projectsList() {
        val list = listOf(
            ProjectWithCount("1", "ЖК «Северный», кв. 47", "г. Пермь, ул. Ленина, 12", day, "Обмер под перепланировку", 0, 3),
            ProjectWithCount("2", "Склад № 2", "Промзона, корп. 5", day - 3, "", 0, 1),
            ProjectWithCount("3", "Школа № 15 — 2 этаж, очень длинное название объекта для проверки переноса", "", day - 30, "", 0, 12),
        )
        compose.setContent { ObmerTheme { ProjectsScreen(list, noop) } }
        compose.onRoot().captureRoboImage(File(TestEnv.outDir, "10_projects_list.png").path)
    }

    @Test
    fun projectsEmpty() {
        compose.setContent { ObmerTheme { ProjectsScreen(emptyList(), noop) } }
        compose.onRoot().captureRoboImage(File(TestEnv.outDir, "11_projects_empty.png").path)
    }

    @Test
    fun projectPlans() {
        val p = ProjectEntity("1", "ЖК «Северный», кв. 47", "г. Пермь, ул. Ленина, 12", day, "Обмер под перепланировку", 0, 0)
        val plans = listOf(PlanSummary("a", "1", "Этаж 1 — кухня-гостиная", 0, 0), PlanSummary("b", "1", "Этаж 1 — санузел", 1, 0), PlanSummary("c", "1", "Этаж 2", 2, 0))
        compose.setContent { ObmerTheme { ProjectScreen(p, plans, ProjectActions({}, {}, { _, _ -> }, { _, _ -> }, {}, {}, { _, _, _, _ -> })) } }
        compose.onRoot().captureRoboImage(File(TestEnv.outDir, "12_project_plans.png").path)
    }
}
