<?php

use App\Http\Controllers\Api\StudyAi\CourseController;
use App\Http\Controllers\Api\StudyAi\LectureUploadController;
use App\Http\Controllers\Api\StudyAiUnifiedController;
use Illuminate\Support\Facades\Route;

/*
|--------------------------------------------------------------------------
| StudyAI API Routes v3.0 (Minimal & Clean)
|--------------------------------------------------------------------------
*/

Route::prefix('v1')->group(function () {
    // 1. Quản lý Môn học
    Route::get('courses', [CourseController::class, 'index']);
    Route::post('courses', [CourseController::class, 'store']);
    Route::put('courses/{courseId}', [CourseController::class, 'update']);
    Route::delete('courses/{courseId}', [CourseController::class, 'destroy']);

    // 2. Tải tài liệu (tự học không audio hoặc kèm ghi âm + mốc chưa hiểu) & Tiến độ hàng đợi
    Route::post('courses/{courseId}/lectures/upload', [LectureUploadController::class, 'upload']);
    Route::get('lectures/{lectureId}/status', [LectureUploadController::class, 'status']);
    Route::post('internal/lectures/{lectureId}/progress', [LectureUploadController::class, 'updateProgress']);

    // 3. Kho lưu trữ Slide / Tài liệu theo Môn
    Route::get('courses/{courseId}/slide-vault', [StudyAiUnifiedController::class, 'getSlideVault']);
    Route::post('courses/{courseId}/slide-vault', [StudyAiUnifiedController::class, 'uploadSlideToVault']);

    // 4. Vở ghi chép Inline & Audio bài giảng
    Route::get('courses/{courseId}/lectures', [StudyAiUnifiedController::class, 'getCourseLectures']);
    Route::get('lectures/{lectureId}/inline-notes', [StudyAiUnifiedController::class, 'getLectureInlineNotes']);
    Route::post('lectures/{lectureId}/blocks/{blockId}/toggle-confused', [StudyAiUnifiedController::class, 'toggleConfusedBlock']);
    Route::get('lectures/{lectureId}/audio', [StudyAiUnifiedController::class, 'streamLectureAudio']);
    Route::put('inline-notes/{noteId}', [StudyAiUnifiedController::class, 'updateInlineNote']);
    Route::delete('inline-notes/{noteId}', [StudyAiUnifiedController::class, 'deleteInlineNote']);
    Route::get('lectures/{lectureId}/export-markdown', [StudyAiUnifiedController::class, 'exportLectureMarkdown']);

    // 5. Mindmap tri thức 3 cấp theo Môn
    Route::get('courses/{courseId}/mindmap', [StudyAiUnifiedController::class, 'getCourseMindmap']);
    Route::patch('mindmap/branches/{branchId}/seen', [StudyAiUnifiedController::class, 'markMindmapBranchSeen']);
    Route::patch('mindmap/leaves/{leafId}/toggle-mastery', [StudyAiUnifiedController::class, 'toggleMindmapLeafMastery']);

    // 6. Từ điển sống theo ngữ cảnh & Kho đã lưu
    Route::post('living-dictionary/lookup', [StudyAiUnifiedController::class, 'lookupLivingTerm']);
    Route::get('courses/{courseId}/living-dictionary/entries', [StudyAiUnifiedController::class, 'getSavedLivingEntries']);
    Route::post('living-dictionary/entries', [StudyAiUnifiedController::class, 'saveLivingDictionaryEntry']);
    Route::patch('living-dictionary/entries/{entryId}/toggle-mastery', [StudyAiUnifiedController::class, 'toggleLivingEntryMastery']);
    Route::delete('living-dictionary/entries/{entryId}', [StudyAiUnifiedController::class, 'deleteLivingEntry']);

    // 7. Feynman Voice Check (Multi-turn Oral Exam), Kho Đề Trắc Nghiệm & Bản đồ nhiệt Lỗ hổng
    Route::post('feynman/evaluate', [StudyAiUnifiedController::class, 'evaluateFeynmanVoice']);
    Route::post('feynman/sessions/{sessionId}/reply', [StudyAiUnifiedController::class, 'replyFeynmanOralQuestion']);
    Route::get('courses/{courseId}/exam-readiness', [StudyAiUnifiedController::class, 'getCourseExamReadiness']);
    Route::post('courses/{courseId}/quizzes/generate', [StudyAiUnifiedController::class, 'generateCourseQuiz']);
    Route::post('lectures/{lectureId}/quizzes/generate', [StudyAiUnifiedController::class, 'generateLectureQuiz']);
    Route::get('courses/{courseId}/quizzes', [StudyAiUnifiedController::class, 'getCourseQuizzes']);
    Route::get('quizzes/{quizId}', [StudyAiUnifiedController::class, 'getQuizDetail']);
    Route::post('quizzes/{quizId}/submit', [StudyAiUnifiedController::class, 'submitQuizAttempt']);
    Route::delete('quizzes/{quizId}', [StudyAiUnifiedController::class, 'deleteCourseQuiz']);
});
