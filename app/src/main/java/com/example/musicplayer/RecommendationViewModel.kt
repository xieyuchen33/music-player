package com.example.musicplayer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

class RecommendationViewModel(application: Application) : AndroidViewModel(application) {

    sealed class UiState {
        object Loading : UiState()
        data class Error(val message: String) : UiState()
        data class Content(
            val songs: List<Song>,
            val isRefreshing: Boolean = false,
            val notice: String? = null,
            val noticeIsError: Boolean = false
        ) : UiState()
    }

    private val _uiState = MutableLiveData<UiState>(UiState.Loading)
    val uiState: LiveData<UiState> = _uiState

    private val repository = MusicDiscoveryRepository()
    private var requestJob: Job? = null
    private var lastQueryTerms: Set<String> = emptySet()
    private var excludedPreviousPaths: Set<String> = emptySet()

    fun loadInitial() {
        if (requestJob?.isActive == true || _uiState.value is UiState.Content) return
        requestBatch(isRefresh = false)
    }

    fun refresh() {
        val current = _uiState.value as? UiState.Content ?: return
        if (current.isRefreshing || requestJob?.isActive == true) return
        requestBatch(isRefresh = true)
    }

    fun retry() {
        if (_uiState.value is UiState.Error) {
            requestBatch(isRefresh = false)
        }
    }

    private fun requestBatch(isRefresh: Boolean) {
        if (requestJob?.isActive == true) return
        val previousContent = _uiState.value as? UiState.Content

        if (isRefresh && previousContent != null) {
            _uiState.value = previousContent.copy(
                isRefreshing = true,
                notice = null,
                noticeIsError = false
            )
        } else {
            _uiState.value = UiState.Loading
        }

        requestJob = viewModelScope.launch {
            try {
                val library = withContext(Dispatchers.IO) {
                    PrefsManager(getApplication()).getImportedSongs() ?: emptyList()
                }
                val libraryPaths = library.map { it.path }.filter { it.isNotBlank() }.toSet()

                val terms = RecommendationDiscoveryTerms.pick(
                    count = TERMS_PER_BATCH,
                    excluded = lastQueryTerms,
                    random = Random.Default
                )
                val fetched = withContext(Dispatchers.IO) {
                    repository.fetch(terms)
                }
                lastQueryTerms = terms.toSet()

                val picks = RecommendationEngine.recommend(
                    candidates = fetched.songs,
                    libraryPaths = libraryPaths,
                    previousPaths = if (isRefresh) excludedPreviousPaths else emptySet(),
                    limit = RecommendationEngine.DEFAULT_BATCH_SIZE,
                    random = Random.Default
                )
                if (picks.isNotEmpty()) {
                    excludedPreviousPaths = picks.map { it.path }.toSet()
                }

                val notice = when {
                    picks.isEmpty() ->
                        "这一批没有找到符合条件的新歌，再换一批试试"

                    picks.size < RecommendationEngine.DEFAULT_BATCH_SIZE && fetched.failedRequests > 0 ->
                        "网络不太稳定，本次找到 ${picks.size} 首新歌，已全部展示"

                    picks.size < RecommendationEngine.DEFAULT_BATCH_SIZE ->
                        "本次找到 ${picks.size} 首曲库外的新歌，已全部展示"

                    else -> null
                }
                _uiState.value = UiState.Content(
                    songs = picks,
                    isRefreshing = false,
                    notice = notice,
                    noticeIsError = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: DiscoveryException) {
                handleFailure(previousContent, e.message ?: "在线推荐暂时不可用，请稍后重试")
            } catch (e: Exception) {
                handleFailure(previousContent, "加载推荐失败，请稍后重试")
            }
        }
    }

    private fun handleFailure(previousContent: UiState.Content?, message: String) {
        if (previousContent != null) {
            // 刷新失败保留旧列表，只显示可重试的提示，不打断浏览。
            _uiState.value = previousContent.copy(
                isRefreshing = false,
                notice = "刷新失败：$message",
                noticeIsError = true
            )
        } else {
            _uiState.value = UiState.Error(message)
        }
    }

    companion object {
        private const val TERMS_PER_BATCH = 4
    }
}
