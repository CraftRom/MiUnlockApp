package com.miunlock.app.ui

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.miunlock.app.data.localNetworkAllowed
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.domain.isLocalHost
import com.miunlock.app.ui.theme.AppIcons
import com.miunlock.app.ui.theme.statusColors

private val ScreenPadding = 16.dp

/** На планшеті та в альбомній орієнтації вміст не розтягується на всю ширину. */
private val MaxContentWidth = 640.dp

private val screenInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/**
 * Каркас усіх екранів: шапка, прокручуваний вміст, закріплені внизу дії.
 *
 * Вміст малюється від краю до краю, а відступи під статус-бар, навігацію, виріз
 * і клавіатуру рахуються тут — окремим екранам про них думати не треба.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    bottomActions: (@Composable RowScope.() -> Unit)? = null,
    itemSpacing: Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val insets = screenInsets
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = insets,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(AppIcons.Back, tr("Назад", "Back", "返回"))
                        }
                    }
                },
                actions = actions,
                windowInsets = insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                scrollBehavior = scroll,
            )
        },
        bottomBar = { bottomActions?.let { BottomActions(it) } },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding()) {
            val direction = LocalLayoutDirection.current
            val side = maxOf(ScreenPadding, (maxWidth - MaxContentWidth) / 2)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = maxOf(side, padding.calculateStartPadding(direction) + ScreenPadding),
                    end = maxOf(side, padding.calculateEndPadding(direction) + ScreenPadding),
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
                content = content,
            )
        }
    }
}

/** Головні дії внизу екрана, над системною навігацією. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BottomActions(content: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Зі збільшеним шрифтом кнопки не вміщаються поруч — переходять у стовпчик.
            FlowRow(
                Modifier
                    .widthIn(max = MaxContentWidth)
                    .padding(horizontal = ScreenPadding, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { content() }
        }
    }
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, null, Modifier.padding(end = 12.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                trailing()
            }
            content()
        }
    }
}

/** Картка без заголовка: рядки в ній ідуть від краю до краю. */
@Composable
fun PlainCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        content = content,
    )
}

/** Рядок, що відкриває інший екран або виконує дію. */
@Composable
fun NavigationRow(title: String, subtitle: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            BodyText(subtitle)
        }
        Icon(AppIcons.Open, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Картка-довідка: видно заголовок, текст розкривається за потреби. */
@Composable
fun ExpandableCard(title: String, icon: ImageVector = AppIcons.Help, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = if (open) tr("Згорнути", "Collapse", "收起") else tr("Розгорнути", "Expand", "展开"),
                    role = Role.Button,
                ) { open = !open }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
            Icon(if (open) AppIcons.Collapse else AppIcons.Expand, null)
        }
        AnimatedVisibility(open) {
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

enum class Tone { NEUTRAL, WAITING, ACTIVE, SUCCESS, WARNING, ERROR }

/** Стан: колір, значок і текст. Зміну озвучує TalkBack. */
@Composable
fun StatusBanner(
    tone: Tone,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer) = when (tone) {
        Tone.NEUTRAL -> colors.surfaceContainerHigh to colors.onSurface
        Tone.WAITING, Tone.ACTIVE -> colors.primaryContainer to colors.onPrimaryContainer
        Tone.SUCCESS -> MaterialTheme.statusColors.successContainer to MaterialTheme.statusColors.onSuccessContainer
        Tone.WARNING -> colors.tertiaryContainer to colors.onTertiaryContainer
        Tone.ERROR -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = onContainer,
    ) {
        Row(Modifier.padding(16.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when (tone) {
                    Tone.WAITING -> Icon(AppIcons.Waiting, null)
                    Tone.ACTIVE -> CircularProgressIndicator(
                        Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.5.dp,
                    )
                    Tone.SUCCESS -> Icon(AppIcons.Done, null)
                    Tone.WARNING -> Icon(AppIcons.Warning, null)
                    Tone.ERROR -> Icon(AppIcons.Error, null)
                    Tone.NEUTRAL -> Icon(AppIcons.About, null)
                }
            }
            Column(
                Modifier.padding(start = 12.dp).weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }
}

/** Рядок із перемикачем: натискається весь, а не лише перемикач. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) BodyText(supporting)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Рядок стану з дією: дозвіл надано або його ще треба надати. */
@Composable
fun ActionRow(title: String, status: String, done: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (done) MaterialTheme.statusColors.success else MaterialTheme.colorScheme.primary,
            )
        }
        Icon(
            if (done) AppIcons.Done else AppIcons.Warning,
            null,
            tint = if (done) MaterialTheme.statusColors.success else MaterialTheme.colorScheme.primary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                icon = {},
            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Головна кнопка з індикатором роботи. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled && !loading) {
        if (loading) {
            CircularProgressIndicator(
                Modifier.padding(end = 8.dp).size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp,
            )
        }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Другорядна дія. Кольори задано явно: типові з Material 3 1.4 сірі, і кнопка здається вимкненою. */
@Composable
fun SecondaryButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.primary),
        border = BorderStroke(1.dp, if (enabled) colors.outline else colors.onSurface.copy(alpha = .12f)),
        content = content,
    )
}

/**
 * Поля проксі. Текст тримається локально: якщо прив’язати поле до сховища, яке
 * відповідає із затримкою, під час швидкого введення губляться символи.
 */
@Composable
fun ProxyFields(
    saved: ProxySettings,
    onChange: (ProxySettings) -> Unit,
    action: @Composable (ProxySettings) -> Unit,
) {
    var draft by remember { mutableStateOf<ProxySettings?>(null) }
    val proxy = draft ?: saved
    fun edit(value: ProxySettings) {
        draft = value
        onChange(value)
    }
    ChoiceRow(
        listOf(ProxyType.NONE to tr("Вимкнено", "Off", "关闭"), ProxyType.HTTP to "HTTP"),
        proxy.type,
    ) { edit(proxy.copy(type = it)) }
    if (proxy.type == ProxyType.HTTP) {
        ProxyField(tr("IP або хост", "IP or host", "IP 或主机"), proxy.host, KeyboardType.Uri) { edit(proxy.copy(host = it.trim())) }
        ProxyField(tr("Порт", "Port", "端口"), proxy.port.takeIf { it > 0 }?.toString().orEmpty(), KeyboardType.Number) { text ->
            edit(proxy.copy(port = text.filter(Char::isDigit).take(5).toIntOrNull() ?: 0))
        }
        ProxyField(tr("Логін (необов’язково)", "Username (optional)", "用户名（可选）"), proxy.username) { edit(proxy.copy(username = it)) }
        ProxyField(
            tr("Пароль (необов’язково)", "Password (optional)", "密码（可选）"),
            proxy.password, KeyboardType.Password, ImeAction.Done,
        ) { edit(proxy.copy(password = it)) }
        if (isLocalHost(proxy.host)) LocalNetworkAccess()
        action(proxy)
    }
}

/** З Android 17 проксі в домашній мережі недоступний, доки людина не дозволить до неї доступ. */
@Composable
private fun LocalNetworkAccess() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var allowed by remember { mutableStateOf(localNetworkAllowed(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = localNetworkAllowed(context)
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Після двох відмов система вікна вже не показує: лишається сторінка застосунку.
        if (!granted && activity?.shouldShowRequestPermissionRationale(LOCAL_NETWORK) == false) openAppDetails(context)
    }
    if (!allowed) {
        ActionRow(
            tr("Доступ до локальної мережі", "Local network access", "本地网络访问权限"),
            tr("Без нього цей проксі недоступний. Натисніть, щоб дозволити", "This proxy is unreachable without it. Tap to allow", "没有此权限将无法使用该代理，点击允许"),
            done = false,
        ) { request.launch(LOCAL_NETWORK) }
    }
}

private const val LOCAL_NETWORK = Manifest.permission.ACCESS_LOCAL_NETWORK

@Composable
private fun ProxyField(
    label: String,
    value: String,
    type: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (type == KeyboardType.Password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = imeAction),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Нумеровані кроки інструкції. */
@Composable
fun Steps(steps: List<String>) {
    steps.forEachIndexed { index, step ->
        Row {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                }
            }
            BodyText(step, Modifier.padding(start = 12.dp).weight(1f))
        }
    }
}

/** Прокручуваний текст діалогу. */
@Composable
internal fun DialogBody(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}
