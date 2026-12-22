package com.studyai.data.api

import com.studyai.data.model.*
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

interface StudyAiApiService {

    // 1. Quản lý Môn học
    @GET("api/v1/courses")
    suspend fun getCourses(): Response<CoursesResponse>

    @POST("api/v1/courses")
    suspend fun createCourse(
        @Body request: CourseCreateUpdateRequest
    ): Response<CourseItemDto>

    @PUT("api/v1/courses/{courseId}")
    suspend fun updateCourse(
        @Path("courseId") courseId: Long,
        @Body request: CourseCreateUpdateRequest
    ): Response<CourseItemDto>

    @DELETE("api/v1/courses/{courseId}")
    suspend fun deleteCourse(
        @Path("courseId") courseId: Long
    ): Response<Map<String, Any>>

    // 2. Kho lưu trữ Tài liệu / Slide theo Môn
    @GET("api/v1/courses/{courseId}/slide-vault")
    suspend fun getSlideVault(
        @Path("courseId") courseId: Long
    ): Response<SlideVaultResponse>

    @Multipart
    @POST("api/v1/courses/{courseId}/slide-vault")
    suspend fun uploadSlideToVault(
        @Path("courseId") courseId: Long,
        @Part slideFile: MultipartBody.Part
    ): Response<VaultUploadResponse>

    // 3. Tải tài liệu (tự học hoặc kèm ghi âm) & Vở ghi chép Inline
    @Multipart
    @POST("api/v1/courses/{courseId}/lectures/upload")
    suspend fun uploadLecture(
        @Path("courseId") courseId: Long,
        @Part("title") title: RequestBody,
        @Part("language") language: RequestBody,
        @Part slideFile: MultipartBody.Part,
        @Part audioFile: MultipartBody.Part? = null,
        @Part("slide_clicks_json") slideClicksJson: RequestBody? = null,
        @Part("confused_timestamps_json") confusedTimestampsJson: RequestBody? = null,
    ): Response<LectureUploadResponse>

    @GET("api/v1/lectures/{lectureId}/status")
    suspend fun getLectureStatus(
        @Path("lectureId") lectureId: Long
    ): Response<LectureStatusResponse>

    @GET("api/v1/courses/{courseId}/lectures")
    suspend fun getCourseLectures(
        @Path("courseId") courseId: Long
    ): Response<CourseLecturesResponse>

    @GET("api/v1/lectures/{lectureId}/inline-notes")
    suspend fun getLectureInlineNotes(
        @Path("lectureId") lectureId: Long
    ): Response<LectureInlineNotesResponse>

    @POST("api/v1/lectures/{lectureId}/blocks/{blockId}/toggle-confused")
    suspend fun toggleConfusedBlock(
        @Path("lectureId") lectureId: Long,
        @Path("blockId") blockId: String
    ): Response<ToggleConfusedResponse>

    @PUT("api/v1/inline-notes/{noteId}")
    suspend fun updateInlineNote(
        @Path("noteId") noteId: Long,
        @Body request: UpdateInlineNoteRequest
    ): Response<UpdateInlineNoteResponse>

    @DELETE("api/v1/inline-notes/{noteId}")
    suspend fun deleteInlineNote(
        @Path("noteId") noteId: Long
    ): Response<DeleteInlineNoteResponse>

    @GET("api/v1/lectures/{lectureId}/export-markdown")
    suspend fun exportLectureMarkdown(
        @Path("lectureId") lectureId: Long
    ): Response<ResponseBody>

    // 4. Mindmap tri thức 3 cấp
    @GET("api/v1/courses/{courseId}/mindmap")
    suspend fun getCourseMindmap(
        @Path("courseId") courseId: Long
    ): Response<CourseMindmapResponse>

    @PATCH("api/v1/mindmap/branches/{branchId}/seen")
    suspend fun markMindmapBranchSeen(
        @Path("branchId") branchId: String
    ): Response<MindmapSeenResponse>

    @PATCH("api/v1/mindmap/leaves/{leafId}/toggle-mastery")
    suspend fun toggleMindmapLeafMastery(
        @Path("leafId") leafId: String
    ): Response<MindmapMasteryResponse>

    // 5. Từ điển sống theo ngữ cảnh
    @POST("api/v1/living-dictionary/lookup")
    suspend fun lookupLivingTerm(
        @Body request: LivingLookupRequestDto
    ): Response<LivingLookupResponseDto>

    @GET("api/v1/courses/{courseId}/living-dictionary/entries")
    suspend fun getSavedLivingEntries(
        @Path("courseId") courseId: Long
    ): Response<SavedLivingEntriesResponseDto>

    @POST("api/v1/living-dictionary/entries")
    suspend fun saveLivingDictionaryEntry(
        @Body request: SaveLivingEntryRequestDto
    ): Response<SavedLivingEntryDto>

    @PATCH("api/v1/living-dictionary/entries/{entryId}/toggle-mastery")
    suspend fun toggleLivingEntryMastery(
        @Path("entryId") entryId: Long
    ): Response<ToggleLivingMasteryResponseDto>

    @DELETE("api/v1/living-dictionary/entries/{entryId}")
    suspend fun deleteLivingEntry(
        @Path("entryId") entryId: Long
    ): Response<Map<String, Any>>

    // 6. Feynman Voice Check & Kho Đề Trắc Nghiệm Ôn Tập
    @Multipart
    @POST("api/v1/feynman/evaluate")
    suspend fun evaluateFeynmanVoice(
        @Part audioFile: MultipartBody.Part,
        @Part("course_id") courseId: RequestBody? = null,
        @Part("vault_slide_id") vaultSlideId: RequestBody? = null,
        @Part("lecture_id") lectureId: RequestBody? = null,
        @Part slideFile: MultipartBody.Part? = null,
        @Part("language") language: RequestBody? = null,
        @Part("focus_start_page") focusStartPage: RequestBody? = null,
        @Part("focus_end_page") focusEndPage: RequestBody? = null,
    ): Response<FeynmanEvalResponseDto>

    @Multipart
    @POST("api/v1/feynman/sessions/{sessionId}/reply")
    suspend fun replyFeynmanOralQuestion(
        @Path("sessionId") sessionId: Long,
        @Part audioFile: MultipartBody.Part,
        @Part("language") language: RequestBody? = null,
    ): Response<FeynmanEvalResponseDto>

    @GET("api/v1/courses/{courseId}/exam-readiness")
    suspend fun getCourseExamReadiness(
        @Path("courseId") courseId: Long
    ): Response<CourseExamReadinessResponseDto>

    @POST("api/v1/courses/{courseId}/quizzes/generate")
    suspend fun generateCourseQuiz(
        @Path("courseId") courseId: Long,
        @Body request: GenerateCourseQuizRequestDto = GenerateCourseQuizRequestDto()
    ): Response<CourseQuizDto>

    @POST("api/v1/lectures/{lectureId}/quizzes/generate")
    suspend fun generateLectureQuiz(
        @Path("lectureId") lectureId: Long,
        @Body request: GenerateQuizRequestDto = GenerateQuizRequestDto()
    ): Response<CourseQuizDto>

    @GET("api/v1/courses/{courseId}/quizzes")
    suspend fun getCourseQuizzes(
        @Path("courseId") courseId: Long
    ): Response<CourseQuizzesResponseDto>

    @POST("api/v1/quizzes/{quizId}/submit")
    suspend fun submitQuizAttempt(
        @Path("quizId") quizId: Long,
        @Body request: SubmitQuizRequestDto
    ): Response<SubmitQuizResponseDto>

    @DELETE("api/v1/quizzes/{quizId}")
    suspend fun deleteCourseQuiz(
        @Path("quizId") quizId: Long
    ): Response<Map<String, Any>>
}
