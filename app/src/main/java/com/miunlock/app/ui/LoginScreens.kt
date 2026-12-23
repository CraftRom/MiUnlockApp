package com.miunlock.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.miunlock.app.R

/** Вхід у Mi Account за паролем і кодом підтвердження. */
@Composable
internal fun LoginScreen(
    account: String,
    password: String,
    code: String,
    status: String,
    working: Boolean,
    codeSent: Boolean,
    canResend: Boolean,
    showQr: Boolean,
    onAccountChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onLogin: () -> Unit,
    onResend: () -> Unit,
    onQr: () -> Unit,
    onClose: () -> Unit,
) {
    AppScaffold(
        title = tr("Вхід у Mi Account", "Mi Account sign-in", "登录小米账号"),
        onBack = onClose,
        bottomActions = {
            if (showQr && !codeSent) {
                OutlinedButton(onQr, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !working) {
                    Text(tr("QR-код", "QR code", "扫码"))
                }
            }
            PrimaryButton(
                if (codeSent) tr("Перевірити код", "Verify code", "验证") else tr("Увійти", "Sign in", "登录"),
                onClick = onLogin,
                modifier = Modifier.weight(1f),
                loading = working,
            )
        },
    ) {
        item { StatusBanner(if (working) Tone.ACTIVE else Tone.NEUTRAL, status) }
        item {
            SectionCard(tr("Дані акаунта", "Account details", "账号信息"), icon = Icons.Filled.AccountCircle) {
                OutlinedTextField(
                    account,
                    onAccountChange,
                    label = { Text(tr("Xiaomi ID, email або телефон", "Xiaomi ID, email or phone", "小米 ID、邮箱或手机号")) },
                    singleLine = true,
                    enabled = !working,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(password, onPasswordChange, enabled = !working, onDone = onLogin)
                if (codeSent) {
                    OutlinedTextField(
                        code,
                        onCodeChange,
                        label = { Text(tr("Код підтвердження", "Verification code", "验证码")) },
                        singleLine = true,
                        enabled = !working,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onLogin() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                // Xiaomi відмовила через часті спроби: повторити можна, не вводячи пароль знову.
                if (canResend) {
                    OutlinedButton(onResend, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !working) {
                        Text(tr("Отримати код знову", "Send code again", "重新获取验证码"))
                    }
                }
                BodyText(
                    tr(
                        "Пароль не зберігається. Код надходить на пошту, а якщо вона недоступна — на телефон.",
                        "The password is not saved. The code goes to your email or, if it is unavailable, to your phone.",
                        "密码不会保存。验证码优先发送至邮箱，邮箱不可用时发送至手机。",
                    ),
                )
            }
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, enabled: Boolean, onDone: () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value,
        onChange,
        label = { Text(tr("Пароль", "Password", "密码")) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye),
                    if (visible) tr("Приховати пароль", "Hide password", "隐藏密码") else tr("Показати пароль", "Show password", "显示密码"),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun QrLoginScreen(bitmap: Bitmap?, status: String, onCancel: () -> Unit) {
    AppScaffold(title = tr("Вхід за QR-кодом", "QR sign-in", "扫码登录"), onBack = onCancel) {
        item {
            SectionCard(tr("Відскануйте код", "Scan the code", "请扫描二维码")) {
                Box(Modifier.fillMaxWidth().heightIn(min = 280.dp), contentAlignment = Alignment.Center) {
                    if (bitmap == null) {
                        CircularProgressIndicator()
                    } else {
                        // Біле поле довкола потрібне сканеру й у темній темі.
                        Image(
                            bitmap.asImageBitmap(),
                            contentDescription = tr("QR-код для входу", "Sign-in QR code", "登录二维码"),
                            modifier = Modifier
                                .background(Color.White, MaterialTheme.shapes.medium)
                                .padding(12.dp)
                                .size(256.dp),
                        )
                    }
                }
                BodyText(status)
            }
        }
    }
}
