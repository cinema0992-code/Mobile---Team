package com.pgh.ghosttable.ui.title

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.remote.AuthRepository
import com.pgh.ghosttable.data.remote.AuthRules
import com.pgh.ghosttable.data.remote.AuthStatus
import com.pgh.ghosttable.data.remote.ServerProfile
import com.pgh.ghosttable.databinding.ActivityTitleBinding
import com.pgh.ghosttable.ui.common.SettingsSheet
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.lobby.LobbyActivity

/** 01 타이틀 + 02 로그인 · 회원가입 시트 */
class TitleActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTitleBinding
    private lateinit var settings: SettingsSheet

    /** CHOOSE = 로그인 폼, NICK = 회원가입 폼 (기존 뷰 ID 를 그대로 쓴다), LOADING = 서버와 통신 중 */
    private enum class Step { CHOOSE, NICK, LOADING }

    private var step = Step.CHOOSE
    private var gender = Gender.MALE

    /** 서버 응답이 늦게 도착했을 때, 이미 닫힌 시트의 요청이면 무시하기 위한 번호 */
    private var requestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // [Ch6 뷰 바인딩] activity_title.xml → ActivityTitleBinding
        binding = ActivityTitleBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        settings = SettingsSheet(binding.settingsSheet)

        // "터치를 눌러 시작!" 깜빡임 [Ch9 anim 리소스]
        binding.txtStart.startAnimation(AnimationUtils.loadAnimation(this, R.anim.blink))

        // [Ch8 클릭 이벤트] 화면 아무 곳이나 누르면 로그인 시트
        binding.content.setOnClickListener { openLogin() }
        binding.btnSettings.setOnClickListener { settings.open() }

        setupLoginSheet()

        // [Ch8 뒤로 가기 — 요즘 방식] 시트가 열려 있으면 시트부터 닫는다 (서버와 통신 중에는 기다린다)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    settings.isOpen -> settings.close()
                    binding.loginSheet.root.visibility == View.VISIBLE ->
                        if (step != Step.LOADING) closeLogin()
                    else -> finish()
                }
            }
        })
    }

    // ---------------- 02 로그인 · 회원가입 시트 ----------------
    private fun setupLoginSheet() {
        val s = binding.loginSheet
        s.btnClose.setOnClickListener { if (step != Step.LOADING) closeLogin() }

        // 로그인 폼
        s.editLoginId.doAfterTextChanged { onLoginInput() }
        s.editLoginPw.doAfterTextChanged { onLoginInput() }
        s.btnLogin.setOnClickListener { submitLogin() }
        s.btnToSignup.setOnClickListener { if (step == Step.CHOOSE) showStep(Step.NICK) }

        // 회원가입 폼
        s.cardMale.setOnClickListener { selectGender(Gender.MALE) }
        s.cardFemale.setOnClickListener { selectGender(Gender.FEMALE) }
        s.editSignId.doAfterTextChanged { checkSignUp() }
        s.editSignPw.doAfterTextChanged { checkSignUp() }
        s.editNick.doAfterTextChanged { checkSignUp() }   // 글자를 칠 때마다 규칙 검사
        s.btnEnter.setOnClickListener { submitSignUp() }
        s.btnToLogin.setOnClickListener { if (step == Step.NICK) showStep(Step.CHOOSE) }
    }

    private fun openLogin() {
        binding.loginSheet.root.show(true)
        // 이미 로그인된 계정이 있으면 아이디 · 비밀번호를 다시 묻지 않고 서버 정보를 불러와 입장한다
        if (AuthRepository.isAvailable(this) && AuthRepository.currentUid != null) {
            continueSignedIn()
        } else {
            showStep(Step.CHOOSE)
        }
    }

    private fun closeLogin() {
        requestId++
        binding.loginSheet.root.show(false)
    }

    /** 로그인 상태가 남아 있을 때: 서버에서 최신 프로필을 읽어 입장 */
    private fun continueSignedIn() {
        showStep(Step.LOADING)
        val id = ++requestId
        AuthRepository.loadProfile { status, profile ->
            if (id != requestId) return@loadProfile
            if (status == AuthStatus.OK && profile != null) {
                enterLobby(profile)
            } else {
                showStep(Step.CHOOSE)
                binding.loginSheet.txtLoginMsg.setText(messageFor(status))
            }
        }
    }

    // ----- 로그인 -----
    private fun loginId() = binding.loginSheet.editLoginId.text.toString()
    private fun loginPw() = binding.loginSheet.editLoginPw.text.toString()

    private fun onLoginInput() {
        val s = binding.loginSheet
        s.btnLogin.isEnabled = AuthRules.idRegex.matches(loginId()) && AuthRules.passwordRegex.matches(loginPw())
        s.txtLoginMsg.text = ""
    }

    private fun submitLogin() {
        if (step != Step.CHOOSE || !binding.loginSheet.btnLogin.isEnabled) return
        if (!AuthRepository.isAvailable(this)) {
            binding.loginSheet.txtLoginMsg.setText(R.string.auth_unavailable)
            return
        }
        hideKeyboard()
        showStep(Step.LOADING)
        val id = ++requestId
        AuthRepository.login(loginId(), loginPw()) { status, profile ->
            if (id != requestId) return@login
            if (status == AuthStatus.OK && profile != null) {
                enterLobby(profile)
            } else {
                showStep(Step.CHOOSE)
                binding.loginSheet.txtLoginMsg.setText(messageFor(status))
            }
        }
    }

    // ----- 회원가입 -----
    private fun selectGender(g: Gender) {
        gender = g
        // selected 상태가 바뀌면 selector 배경(bg_gender_*)이 알아서 바뀐다 [Ch9 selector]
        binding.loginSheet.cardMale.isSelected = g == Gender.MALE
        binding.loginSheet.cardFemale.isSelected = g == Gender.FEMALE
    }

    /** 아이디 · 비밀번호 · 닉네임이 모두 규칙에 맞아야 가입 버튼이 켜진다 */
    private fun checkSignUp() {
        val s = binding.loginSheet
        val idOk = checkField(s.editSignId, s.txtSignIdMsg, AuthRules.idRegex.matches(s.editSignId.text),
            R.string.id_ok, R.string.id_invalid)
        val pwOk = checkField(s.editSignPw, s.txtSignPwMsg, AuthRules.passwordRegex.matches(s.editSignPw.text),
            R.string.pw_ok, R.string.pw_invalid)
        val nick = s.editNick.text.toString()
        val nickOk = checkField(s.editNick, s.txtNickMsg, Rules.nickRegex.matches(nick),
            R.string.nick_ok, if (nick.length < 2) R.string.nick_short else R.string.nick_invalid)
        s.txtSignMsg.text = ""
        s.btnEnter.isEnabled = idOk && pwOk && nickOk
    }

    /** 입력칸 하나의 검사 결과를 칸 테두리와 안내 글자에 보여 준다. @return 규칙에 맞으면 true */
    private fun checkField(edit: EditText, msg: TextView, valid: Boolean, okText: Int, badText: Int): Boolean {
        when {
            edit.text.isEmpty() -> {
                msg.text = ""
                edit.setBackgroundResource(R.drawable.bg_input)
            }
            valid -> {
                msg.setText(okText)
                msg.setTextColor(color(R.color.green))
                edit.setBackgroundResource(R.drawable.bg_input_ok)
            }
            else -> {
                msg.setText(badText)
                msg.setTextColor(color(R.color.mag))
                edit.setBackgroundResource(R.drawable.bg_input_error)
            }
        }
        return valid
    }

    private fun submitSignUp() {
        val s = binding.loginSheet
        if (step != Step.NICK || !s.btnEnter.isEnabled) return
        if (!AuthRepository.isAvailable(this)) {
            s.txtSignMsg.setText(R.string.auth_unavailable)
            return
        }
        hideKeyboard()
        showStep(Step.LOADING)
        val id = ++requestId
        AuthRepository.signUp(
            s.editSignId.text.toString(),
            s.editSignPw.text.toString(),
            s.editNick.text.toString(),
            gender
        ) { status, profile ->
            if (id != requestId) return@signUp
            if (status == AuthStatus.OK && profile != null) {
                enterLobby(profile)   // 새 계정: Lv.1 · 코인 900 · 0승 0패
            } else {
                showStep(Step.NICK)
                showSignUpError(status)
            }
        }
    }

    private fun showSignUpError(status: AuthStatus) {
        val s = binding.loginSheet
        when (status) {
            AuthStatus.ID_TAKEN -> {
                s.txtSignIdMsg.setText(R.string.auth_id_taken)
                s.txtSignIdMsg.setTextColor(color(R.color.mag))
                s.editSignId.setBackgroundResource(R.drawable.bg_input_error)
            }
            AuthStatus.NICK_TAKEN -> {
                s.txtNickMsg.setText(R.string.auth_nick_taken)
                s.txtNickMsg.setTextColor(color(R.color.mag))
                s.editNick.setBackgroundResource(R.drawable.bg_input_error)
            }
            else -> s.txtSignMsg.setText(messageFor(status))
        }
    }

    private fun messageFor(status: AuthStatus): Int = when (status) {
        AuthStatus.INVALID_INPUT -> R.string.auth_invalid
        AuthStatus.ID_TAKEN -> R.string.auth_id_taken
        AuthStatus.NICK_TAKEN -> R.string.auth_nick_taken
        AuthStatus.WRONG_CREDENTIALS -> R.string.auth_wrong
        AuthStatus.NETWORK -> R.string.auth_network
        AuthStatus.TOO_MANY -> R.string.auth_too_many
        AuthStatus.NOT_ENABLED -> R.string.auth_not_enabled
        AuthStatus.NO_PROFILE -> R.string.auth_no_profile
        AuthStatus.PROFILE_LOAD -> R.string.auth_profile_load
        AuthStatus.OK, AuthStatus.UNKNOWN -> R.string.auth_unknown
    }

    // ----- 화면 단계 -----
    private fun showStep(next: Step) {
        step = next
        val s = binding.loginSheet
        s.stepChoose.show(next == Step.CHOOSE)
        s.stepNick.show(next == Step.NICK)
        s.stepLoading.show(next == Step.LOADING)
        s.btnClose.show(next != Step.LOADING)
        when (next) {
            Step.CHOOSE -> {
                s.txtTitle.setText(R.string.login_title)
                s.txtDesc.setText(R.string.login_desc)
                onLoginInputKeepMessage()
            }
            Step.NICK -> {
                s.txtTitle.setText(R.string.login_nick_title)
                s.txtDesc.setText(R.string.login_nick_desc)
                selectGender(gender)
                checkSignUp()
            }
            Step.LOADING -> {
                s.txtTitle.setText(R.string.login_loading_title)
                s.txtDesc.setText(R.string.login_loading_desc)
            }
        }
    }

    /** 로그인 폼으로 돌아왔을 때 버튼 상태만 맞춘다 (방금 받은 오류 안내는 지우지 않는다) */
    private fun onLoginInputKeepMessage() {
        val s = binding.loginSheet
        s.btnLogin.isEnabled = AuthRules.idRegex.matches(loginId()) && AuthRules.passwordRegex.matches(loginPw())
    }

    private fun hideKeyboard() {
        val view = currentFocus ?: return
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
    }

    /** 서버에서 받은 내 정보를 AppState 에 넣고 로비로 */
    private fun enterLobby(profile: ServerProfile) {
        AccountStore.applyProfile(this, profile)
        toast(getString(R.string.toast_welcome, AppState.shownNick))
        startActivity(Intent(this, LobbyActivity::class.java))
        finish()   // 로비에서 뒤로 가기를 눌러도 타이틀로 돌아오지 않게
    }

    override fun onDestroy() {
        requestId++   // 늦게 도착한 서버 응답은 무시
        super.onDestroy()
    }
}
