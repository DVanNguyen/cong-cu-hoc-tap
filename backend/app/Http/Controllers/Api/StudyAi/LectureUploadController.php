<?php

namespace App\Http\Controllers\Api\StudyAi;

use App\Http\Controllers\Controller;
use App\Jobs\ProcessLectureJob;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\File;
use Illuminate\Support\Facades\Log;

class LectureUploadController extends Controller
{
    private function triggerBackgroundQueueOnce(): void
    {
        try {
            $artisan = base_path('artisan');
            if (PHP_OS_FAMILY === 'Windows') {
                $cmd = 'start /B "" php "' . $artisan . '" queue:work --stop-when-empty --timeout=1800 --tries=2 >NUL 2>&1';
                @pclose(@popen($cmd, 'r'));
            } else {
                $cmd = 'nohup php "' . $artisan . '" queue:work --stop-when-empty --timeout=1800 --tries=2 >/dev/null 2>&1 &';
                @exec($cmd);
            }
        } catch (\Throwable $e) {
            Log::warning('triggerBackgroundQueueOnce notice: ' . $e->getMessage());
        }
    }

    /**
     * POST /api/v1/courses/{courseId}/lectures/upload
     */
    public function upload(Request $request, int $courseId)
    {
        @set_time_limit(600);
        @ini_set('memory_limit', '1024M');

        $course = DB::table('courses')->where('id', $courseId)->first();
        if (!$course) {
            return response()->json(['error' => 'Course not found'], 404);
        }

        $validated = $request->validate([
            'title' => 'required|string|max:200',
            'language' => 'nullable|in:auto,vi,en',
            'slide_file' => 'required|file|max:102400',
            'audio_file' => 'nullable|file|max:524288',
            'slide_clicks_json' => 'nullable|string',
            'confused_timestamps_json' => 'nullable|string',
        ]);

        $slideFile = $request->file('slide_file');
        $audioFile = $request->hasFile('audio_file') ? $request->file('audio_file') : null;

        $slideExt = strtolower($slideFile->getClientOriginalExtension() ?: '');
        $allowedSlideExts = ['pdf', 'docx', 'doc', 'pptx', 'ppt', 'txt', 'md'];
        if (!in_array($slideExt, $allowedSlideExts, true)) {
            $mime = strtolower((string) $slideFile->getMimeType());
            if (str_contains($mime, 'pdf')) {
                $slideExt = 'pdf';
            } elseif (str_contains($mime, 'wordprocessingml')) {
                $slideExt = 'docx';
            } elseif (str_contains($mime, 'presentationml')) {
                $slideExt = 'pptx';
            } else {
                return response()->json([
                    'error' => 'Định dạng tài liệu không hợp lệ. Hỗ trợ: .pdf, .docx, .doc, .pptx, .ppt, .txt, .md',
                ], 422);
            }
        }

        $title = $validated['title'];
        $language = $validated['language'] ?? 'auto';

        $lectureId = DB::table('lectures')->insertGetId([
            'course_id' => $courseId,
            'title' => $title,
            'language_mode' => $language,
            'processing_status' => 'queued',
            'progress_percent' => 5,
            'status' => 'processing',
            'created_at' => now(),
            'updated_at' => now(),
        ]);

        $storageDir = storage_path("app/private/lectures/{$lectureId}");
        File::ensureDirectoryExists($storageDir);

        $slideName = 'slide_' . time() . '.' . $slideExt;
        $slideFile->move($storageDir, $slideName);
        $slideAbsPath = $storageDir . DIRECTORY_SEPARATOR . $slideName;

        $audioAbsPath = null;
        if ($audioFile !== null) {
            $audioExt = strtolower($audioFile->getClientOriginalExtension() ?: '');
            $allowedAudioExts = ['m4a', 'mp3', 'wav', 'aac', 'ogg', 'mp4', 'webm', '3gp', 'flac', 'amr'];
            if (!in_array($audioExt, $allowedAudioExts, true)) {
                $audioExt = 'm4a';
            }
            $audioName = 'audio_' . time() . '.' . $audioExt;
            $audioFile->move($storageDir, $audioName);
            $audioAbsPath = $storageDir . DIRECTORY_SEPARATOR . $audioName;
        }

        DB::table('lectures')->where('id', $lectureId)->update([
            'slide_file_path' => $slideAbsPath,
            'audio_file_path' => $audioAbsPath,
            'slide_path' => $slideAbsPath,
            'audio_path' => $audioAbsPath,
            'updated_at' => now(),
        ]);

        $slideClicks = null;
        if (!empty($validated['slide_clicks_json'])) {
            $slideClicks = json_decode($validated['slide_clicks_json'], true);
        }

        $confusedTimestamps = null;
        if (!empty($validated['confused_timestamps_json'])) {
            $decodedTs = json_decode($validated['confused_timestamps_json'], true);
            if (is_array($decodedTs)) {
                $confusedTimestamps = array_values(array_map('floatval', $decodedTs));
            }
        }

        ProcessLectureJob::dispatch($lectureId, $slideClicks, $confusedTimestamps);
        $this->triggerBackgroundQueueOnce();

        return response()->json([
            'lecture_id' => $lectureId,
            'processing_status' => 'queued',
            'progress_percent' => 5,
        ], 202);
    }

    /**
     * GET /api/v1/lectures/{lectureId}/status
     */
    public function status(int $lectureId)
    {
        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['error' => 'Lecture not found'], 404);
        }

        return response()->json([
            'lecture_id' => (int) $lecture->id,
            'processing_status' => (string) ($lecture->processing_status ?? 'queued'),
            'progress_percent' => (int) ($lecture->progress_percent ?? 0),
            'error_message' => $lecture->error_message ? (string) $lecture->error_message : null,
        ]);
    }

    /**
     * POST /api/v1/internal/lectures/{lectureId}/progress
     */
    public function updateProgress(Request $request, int $lectureId)
    {
        $expectedSecret = env('LARAVEL_WEBHOOK_SECRET', 'studyai_secret_token_2026');
        $secretHeader = $request->header('X-Webhook-Secret') ?: $request->input('webhook_secret');

        if ($secretHeader !== $expectedSecret) {
            return response()->json(['error' => 'Unauthorized webhook'], 401);
        }

        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['error' => 'Lecture not found'], 404);
        }

        $validated = $request->validate([
            'processing_status' => 'required|string',
            'progress_percent' => 'required|integer|min:0|max:100',
            'error_message' => 'nullable|string',
        ]);

        $updates = [
            'processing_status' => $validated['processing_status'],
            'progress_percent' => $validated['progress_percent'],
            'updated_at' => now(),
        ];

        if (isset($validated['error_message'])) {
            $updates['error_message'] = $validated['error_message'];
        }

        if ($validated['progress_percent'] >= 100) {
            $updates['status'] = 'completed';
        }

        DB::table('lectures')->where('id', $lectureId)->update($updates);

        return response()->json(['ok' => true]);
    }
}
