package com.example.guangnian.feature.web

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import com.example.guangnian.feature.update.AppUpdater
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun WebPortalAddressScreen(
    initialIp: String,
    initialPort: Int,
    onOpen: (ip: String, port: Int) -> Unit,
) {
    var ip by remember(initialIp) { mutableStateOf(initialIp) }
    var portText by remember(initialPort) { mutableStateOf(initialPort.toString()) }
    var isSearching by remember { mutableStateOf(false) }
    var searchMessage by remember { mutableStateOf<String?>(null) }
    var isSuccessMsg by remember { mutableStateOf(false) }

    val scanner = rememberRobotDeviceScanner()
    val coroutineScope = rememberCoroutineScope()

    val parsedPort = portText.toIntOrNull()
    val ipIsValid = isValidIpv4(ip)
    val portIsValid = parsedPort != null && parsedPort in 1..65535

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070C16))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp),
            shape = RoundedCornerShape(14.dp),
            backgroundColor = Color(0xFF101827),
            border = BorderStroke(1.dp, Color(0xFF1E2D44)),
            elevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.Center
            ) {
                // 顶部标题与简述
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "峰客机器人 Web 控制",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "v${AppUpdater.rememberAppVersion()}",
                            color = Color(0xFF475569),
                            fontSize = 11.sp
                        )
                        Text(
                            text = "检查更新",
                            color = Color(0xFF22D3E6),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { AppUpdater.checkUpdate() }.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "输入机器人 IP 地址与端口，在 App 内连接控制页面。",
                    color = Color(0xFF8E9EB5),
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(8.dp))

                // 自动获取局域网设备 IP 区域
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .border(
                            width = 1.dp,
                            color = if (isSearching) Color(0xFF22D3E6) else Color(0xFF1B2A40),
                            shape = RoundedCornerShape(8.dp)
                        ),
                    backgroundColor = Color(0xFF09111F),
                    elevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .background(Color(0xFF22D3E6).copy(alpha = 0.12f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSearching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = Color(0xFF22D3E6),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = null,
                                        tint = Color(0xFF22D3E6),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (isSearching) "正在搜索局域网设备..." else "自动获取机器人 IP",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (isSearching) "UDP 39020 监听中 (2~3s)" else "搜索当前局域网下的机器人信息",
                                    color = Color(0xFF7A8CA5),
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (isSearching) return@Button
                                isSearching = true
                                searchMessage = null
                                coroutineScope.launch {
                                    val found = scanner.scan(timeoutMs = 3000L)
                                    isSearching = false
                                    if (found != null) {
                                        ip = found.wifi_ip
                                        portText = found.web_port.toString()
                                        isSuccessMsg = true
                                        searchMessage = "✓ 已自动找到机器人：${found.wifi_ip}:${found.web_port}"
                                    } else {
                                        isSuccessMsg = false
                                        searchMessage = "⚠️ 未搜索到设备，请确认机器人已上线并连入同一 Wi-Fi"
                                    }
                                }
                            },
                            enabled = !isSearching,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFF22D3E6),
                                contentColor = Color(0xFF04131A),
                                disabledBackgroundColor = Color(0xFF1E2C3D),
                                disabledContentColor = Color(0xFF52637A)
                            ),
                            elevation = ButtonDefaults.elevation(defaultElevation = 0.dp)
                        ) {
                            Text(
                                text = if (isSearching) "搜索中..." else "搜索设备",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (searchMessage != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = searchMessage!!,
                        color = if (isSuccessMsg) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(Modifier.height(8.dp))

                // 输入框区域
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { value ->
                            if (value.length <= 15 && value.all { it.isDigit() || it == '.' }) ip = value
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("机器人 IP 地址", fontSize = 11.sp) },
                        placeholder = { Text("192.168.123.164", fontSize = 11.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        colors = webFieldColors()
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { value ->
                            if (value.length <= 5 && value.all { it.isDigit() }) portText = value
                        },
                        modifier = Modifier.width(118.dp),
                        singleLine = true,
                        label = { Text("端口", fontSize = 11.sp) },
                        placeholder = { Text("8080", fontSize = 11.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = webFieldColors()
                    )
                }

                Spacer(Modifier.height(3.dp))
                if (ip.isNotBlank() && !ipIsValid) {
                    Text("请输入有效的 IPv4 地址", color = Color(0xFFFF8A8A), fontSize = 10.sp)
                } else if (portText.isNotBlank() && !portIsValid) {
                    Text("端口范围为 1–65535", color = Color(0xFFFF8A8A), fontSize = 10.sp)
                } else {
                    Text(
                        text = if (ip.isNotBlank() && portText.isNotBlank()) "目标地址: http://$ip:$portText/" else "",
                        color = Color(0xFF5EEAD4),
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { parsedPort?.let { onOpen(ip.trim(), it) } },
                    enabled = ipIsValid && portIsValid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = Color(0xFF22D3E6),
                        contentColor = Color(0xFF04131A),
                        disabledBackgroundColor = Color(0xFF223044),
                        disabledContentColor = Color(0xFF64748B)
                    )
                ) {
                    Text("打开机器人 Web", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "地址会保存在此设备，下次打开可直接使用或修改。",
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                    fontSize = 10.sp
                )
            }
        }
    }
}

private fun isValidIpv4(value: String): Boolean {
    val parts = value.trim().split('.')
    return parts.size == 4 && parts.all { part ->
        part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
            (part.toIntOrNull()?.let { it in 0..255 } == true)
    }
}

@Composable
private fun webFieldColors() = TextFieldDefaults.outlinedTextFieldColors(
    textColor = Color.White,
    backgroundColor = Color(0xFF09101D),
    focusedBorderColor = Color(0xFF22D3E6),
    unfocusedBorderColor = Color(0xFF202D42),
    focusedLabelColor = Color(0xFF22D3E6),
    unfocusedLabelColor = Color(0xFF7A8CA5),
    cursorColor = Color(0xFF22D3E6)
)
