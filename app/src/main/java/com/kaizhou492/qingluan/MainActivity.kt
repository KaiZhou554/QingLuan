package com.kaizhou492.qingluan


import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaizhou492.qingluan.ui.theme.QingLuanTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

// --- 数据类，用于表示UI状态 ---
data class AppUiState(
    val hasPermission: Boolean = false,
    val savePath: String = "sdcard/Download/QingLuan",
    val fileStatus: FileStatus = FileStatus.Idle
)

sealed class FileStatus {
    object Idle : FileStatus() // 空闲状态
    data class Processing(val fileName: String) : FileStatus() // 正在处理
    data class Success(val fileName: String, val path: String) : FileStatus() // 成功
    data class Error(val message: String) : FileStatus() // 失败
}


// --- ViewModel: 负责处理所有业务逻辑，和UI分离 ---
class MainViewModel : ViewModel() {
    private val _uiState = mutableStateOf(AppUiState())
    val uiState: State<AppUiState> = _uiState

    // 检查权限状态
    fun checkPermission() {
        val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val result = Environment.isExternalStorageManager()
            println("DEBUG: Android R+ 权限检测结果: $result")
            result
        } else {
            println("DEBUG: Android 11以下默认有权限")
            true
        }
        println("DEBUG: checkPermission() 最终 hasPermission = $hasPermission")
        _uiState.value = _uiState.value.copy(hasPermission = hasPermission)
    }

    // 更新保存路径
    fun updateSavePath(uri: Uri, contentResolver: android.content.ContentResolver) {
        // (可选的高级功能) 这里可以添加逻辑将Uri转换为可读路径并保存
    }

    // 核心功能：从Uri保存文件
    fun saveFileFromUri(uri: Uri, contentResolver: android.content.ContentResolver) {
        println("DEBUG: saveFileFromUri() called, uri = $uri")
        viewModelScope.launch(Dispatchers.IO) {
            val fileName = getFileName(uri, contentResolver) ?: "file_${System.currentTimeMillis()}"
            println("DEBUG: saveFileFromUri() fileName = $fileName")
            withContext(Dispatchers.Main) {
                _uiState.value = _uiState.value.copy(fileStatus = FileStatus.Processing(fileName))
            }
            try {
                // 步骤 3: 存到 Download/QingLuan 中
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val qingLuanDir = File(downloadsDir, "QingLuan")
                println("DEBUG: 保存目录 = ${qingLuanDir.absolutePath}")
                if (!qingLuanDir.exists()) {
                    val created = qingLuanDir.mkdirs()
                    println("DEBUG: 创建目录结果 = $created")
                }
                val destinationFile = File(qingLuanDir, fileName)
                println("DEBUG: 目标文件 = ${destinationFile.absolutePath}")
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    FileOutputStream(destinationFile).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                println("DEBUG: 文件保存成功")
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(fileStatus = FileStatus.Success(fileName, destinationFile.path))
                }
            } catch (e: Exception) {
                println("DEBUG: 文件保存失败: ${e.message}")
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(fileStatus = FileStatus.Error("保存失败: ${e.message}"))
                }
            }
        }
    }

    // 重置文件状态
    fun resetFileStatus() {
        _uiState.value = _uiState.value.copy(fileStatus = FileStatus.Idle)
    }

    // 帮助函数：从Uri获取文件名
    private fun getFileName(uri: Uri, contentResolver: android.content.ContentResolver): String? {
        var fileName: String? = null
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val displayNameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if(displayNameIndex != -1) {
                    fileName = cursor.getString(displayNameIndex)
                }
            }
        }
        return fileName
    }
}


// --- Activity: 应用的入口和窗口 ---
class MainActivity : ComponentActivity() {

    private val viewModel = MainViewModel()

    // 现代的权限请求方式
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // 当用户从设置页面返回时，重新检查权限
        viewModel.checkPermission()
    }

    // (可选) 现代的文件目录选择器
    private val directoryPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.also { uri ->
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                viewModel.updateSavePath(uri, contentResolver)
                Toast.makeText(this, "保存路径已更新", Toast.LENGTH_SHORT).show()
            }
        }
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 处理应用启动时传入的文件
        handleIncomingIntent(intent)

        setContent {
            QingLuanTheme {
                QingLuanApp(
                    viewModel = viewModel,
                    onRequestPermission = ::launchPermissionSettings,
                    onChangeDirectory = ::launchDirectoryPicker
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 每次返回应用时都检查一下权限，确保状态是正确的
        viewModel.checkPermission()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // 如果应用已在后台运行，通过此方法接收新文件
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        println("DEBUG: handleIncomingIntent() called, intent = $intent")
        viewModel.checkPermission() // 确保每次处理前刷新权限状态
        println("DEBUG: 当前 hasPermission = ${viewModel.uiState.value.hasPermission}")
        if (intent?.action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            println("DEBUG: 收到分享 intent, uri = $uri")
            uri?.let {
                if (viewModel.uiState.value.hasPermission) {
                    println("DEBUG: 权限已授予，开始保存文件")
                    viewModel.saveFileFromUri(it, contentResolver)
                } else {
                    println("DEBUG: 权限未授予，弹出提示")
                    Toast.makeText(this, "需要文件权限才能保存", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // 跳转到系统设置页面让用户授权
    private fun launchPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                intent.addCategory("android.intent.category.DEFAULT")
                intent.data = Uri.parse("package:$packageName")
                requestPermissionLauncher.launch(intent)
            } catch (e: Exception) {
                val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                requestPermissionLauncher.launch(intent)
            }
        }
    }

    // (可选) 启动文件夹选择器
    private fun launchDirectoryPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        directoryPickerLauncher.launch(intent)
    }
}


// --- Composable UI: 所有的界面元素 ---
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QingLuanApp(
    viewModel: MainViewModel,
    onRequestPermission: () -> Unit,
    onChangeDirectory: () -> Unit
) {
    val uiState by viewModel.uiState

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("青鸾 QingLuan", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 根据文件状态显示不同卡片
            AnimatedVisibility(
                visible = uiState.fileStatus is FileStatus.Idle,
                enter = fadeIn(), exit = fadeOut()
            ) {
                WelcomeCard()
            }
            AnimatedVisibility(
                visible = uiState.fileStatus !is FileStatus.Idle,
                enter = fadeIn(), exit = fadeOut()
            ) {
                FileStatusCard(fileStatus = uiState.fileStatus, onDismiss = { viewModel.resetFileStatus() })
            }

            PermissionCard(
                hasPermission = uiState.hasPermission,
                onRequestPermission = onRequestPermission
            )

            SavePathCard(
                savePath = uiState.savePath,
                onChangeDirectory = onChangeDirectory
            )
        }
    }
}

@Composable
fun WelcomeCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.WindPower,
                contentDescription = "青鸾图标",
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(12.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "欢迎使用 青鸾",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "在任何应用中选择“分享”或“打开方式”，然后选择“青鸾”，即可快速将文件保存到指定位置。",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


@Composable
fun FileStatusCard(fileStatus: FileStatus, onDismiss: () -> Unit) {
    val icon: ImageVector
    val tint: Color
    val title: String
    val description: String

    when(fileStatus) {
        is FileStatus.Processing -> {
            icon = Icons.Rounded.HourglassTop
            tint = MaterialTheme.colorScheme.secondary
            title = "正在保存文件..."
            description = fileStatus.fileName
        }
        is FileStatus.Success -> {
            icon = Icons.Rounded.CheckCircle
            tint = Color(0xFF388E3C) // Green
            title = "保存成功！"
            description = "文件已保存至: ${fileStatus.path}"
        }
        is FileStatus.Error -> {
            icon = Icons.Rounded.Error
            tint = MaterialTheme.colorScheme.error
            title = "出现错误"
            description = fileStatus.message
        }
        is FileStatus.Idle -> return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (fileStatus is FileStatus.Processing) {
                CircularProgressIndicator(modifier = Modifier.size(48.dp), color = tint, strokeWidth = 3.dp)
            } else {
                Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(48.dp))
            }

            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (fileStatus !is FileStatus.Processing) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
        }
    }
}


@Composable
fun PermissionCard(hasPermission: Boolean, onRequestPermission: () -> Unit) {
    val icon = if (hasPermission) Icons.Rounded.LockOpen else Icons.Rounded.Lock
    val tint = if (hasPermission) Color(0xFF388E3C) else MaterialTheme.colorScheme.error
    val title = "文件管理权限"
    val description = if (hasPermission) "权限已授予，应用可正常读写文件。" else "需要此权限才能将分享的文件保存到手机存储中。"

    InfoCard(icon, tint, title, description) {
        if (!hasPermission) {
            Button(onClick = onRequestPermission) {
                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text("前往授权")
            }
        }
    }
}

@Composable
fun SavePathCard(savePath: String, onChangeDirectory: () -> Unit) {
    InfoCard(
        icon = Icons.Rounded.Folder,
        tint = MaterialTheme.colorScheme.primary,
        title = "文件保存位置",
        description = "当前默认保存路径: $savePath"
    ) {
        // (可选) 暂时禁用更改目录功能，因为它依赖于更复杂的SAF框架
        // 如果需要，可以启用下面的按钮
        /* OutlinedButton(onClick = onChangeDirectory) {
            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text("更改目录")
        }
        */
    }
}


@Composable
fun InfoCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    description: String,
    actions: @Composable (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = icon, contentDescription = title, tint = tint, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(16.dp))
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions?.let {
                Spacer(Modifier.height(16.dp))
                Box(modifier = Modifier.align(Alignment.End)) {
                    it()
                }
            }
        }
    }
}
