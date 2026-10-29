package com.pgh.ghosttable.ui.title

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.animation.AnimationUtils
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.databinding.ActivityTitleBinding
import com.pgh.ghosttable.ui.common.SettingsSheet
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.lobby.LobbyActivity

/** 01 타이틀 + 02 로그인 시트 */
class TitleActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTitleBinding
    private lateinit var settings: SettingsSheet
    private val handler = Handler(Looper.getMainLooper())

    private enum class Step { CHOOSE, NICK, LOADING }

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

        // [Ch8 뒤로 가기 — 요즘 방식] 시트가 열려 있으면 시트부터 닫는다
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    settings.isOpen -> settings.close()
                    binding.loginSheet.root.visibility == android.view.View.VISIBLE -> closeLogin()
                    else -> finish()
                }
            }
        })
    }

    // ---------------- 02 로그인 시트 ----------------
    private fun setupLoginSheet() {
        val s = binding.loginSheet
        s.btnClose.setOnClickListener { closeLogin() }
        s.btnGuest.setOnClickListener { login() }
        s.btnGoogle.setOnClickListener { login() }   // Google 로그인은 Firebase 연동 때 구현

        s.cardMale.setOnClickListener { selectGender(Gender.MALE) }
        s.cardFemale.setOnClickListener { selectGender(Gender.FEMALE) }

        // 글자를 칠 때마다 닉네임 규칙 검사
        s.editNick.doAfterTextChanged { checkNick() }

        s.btnEnter.setOnClickListener {
            AppState.nick = s.editNick.text.toString()
            // 처음 가입: 닉네임과 성별을 저장한다. 성별은 이후 바꿀 수 없다.
            AccountStore.save(this, AppState.nick, AppState.gender)
            showStep(Step.LOADING)
            handler.postDelayed({ enterLobby() }, 1300)   // 접속 중 연출
        }
    }

    /** 이 기기에 만든 계정이 있으면 그 계정(성별 고정)으로 바로 입장, 없으면 시민 등록 */
    private fun login() {
        val account = AccountStore.load(this)
        if (account == null) {
            showStep(Step.NICK)
            return
        }
        AppState.nick = account.nick
        AppState.gender = account.gender
        showStep(Step.LOADING)
        handler.postDelayed({ enterLobby() }, 1300)
    }

    private fun openLogin() {
        binding.loginSheet.root.show(true)
        showStep(Step.CHOOSE)
    }

    private fun closeLogin() {
        handler.removeCallbacksAndMessages(null)
        binding.loginSheet.root.show(false)
    }

    private fun showStep(step: Step) {
        val s = binding.loginSheet
        s.stepChoose.show(step == Step.CHOOSE)
        s.stepNick.show(step == Step.NICK)
        s.stepLoading.show(step == Step.LOADING)
        s.btnClose.show(step != Step.LOADING)
        when (step) {
            Step.CHOOSE -> {
                s.txtTitle.setText(R.string.login_title)
                // 저장된 계정이 있으면 '○○ 계정으로 계속하기'
                val account = AccountStore.load(this)
                s.txtDesc.text = if (account != null) getString(R.string.login_saved_desc, account.nick) else getString(R.string.login_desc)
                s.btnGuest.text = if (account != null) getString(R.string.login_continue, account.nick) else getString(R.string.login_guest)
            }
            Step.NICK -> {
                s.txtTitle.setText(R.string.login_nick_title)
                s.txtDesc.setText(R.string.login_nick_desc)
                selectGender(AppState.gender)
                s.editNick.setText(AppState.nick)
                checkNick()
            }
            Step.LOADING -> {
                s.txtTitle.setText(R.string.login_loading_title)
                s.txtDesc.setText(R.string.login_loading_desc)
            }
        }
    }

    private fun selectGender(g: Gender) {
        AppState.gender = g
        // selected 상태가 바뀌면 selector 배경(bg_gender_*)이 알아서 바뀐다 [Ch9 selector]
        binding.loginSheet.cardMale.isSelected = g == Gender.MALE
        binding.loginSheet.cardFemale.isSelected = g == Gender.FEMALE
    }

    private fun checkNick() {
        val s = binding.loginSheet
        val nick = s.editNick.text.toString()
        val valid = Rules.nickRegex.matches(nick)
        s.btnEnter.isEnabled = valid
        when {
            nick.isEmpty() -> {
                s.txtNickMsg.text = ""
                s.editNick.setBackgroundResource(R.drawable.bg_input)
            }
            valid -> {
                s.txtNickMsg.setText(R.string.nick_ok)
                s.txtNickMsg.setTextColor(color(R.color.green))
                s.editNick.setBackgroundResource(R.drawable.bg_input_ok)
            }
            else -> {
                s.txtNickMsg.setText(if (nick.length < 2) R.string.nick_short else R.string.nick_invalid)
                s.txtNickMsg.setTextColor(color(R.color.mag))
                s.editNick.setBackgroundResource(R.drawable.bg_input_error)
            }
        }
    }

    private fun enterLobby() {
        toast(getString(R.string.toast_welcome, AppState.shownNick))
        startActivity(Intent(this, LobbyActivity::class.java))
        finish()   // 로비에서 뒤로 가기를 눌러도 타이틀로 돌아오지 않게
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
