<?php

namespace App\Jobs;

use App\Http\Controllers\Api\StudyAiUnifiedController;
use Illuminate\Bus\Queueable;
use Illuminate\Contracts\Queue\ShouldQueue;
use Illuminate\Foundation\Bus\Dispatchable;
use Illuminate\Queue\InteractsWithQueue;
use Illuminate\Queue\SerializesModels;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Log;
use Illuminate\Support\Facades\Schema;
use Illuminate\Support\Facades\Storage;
use Throwable;

class ProcessLectureJob implements ShouldQueue
{
    use Dispatchable, InteractsWithQueue, Queueable, SerializesModels;

    public int $timeout = 1800;
    public int $tries = 2;

    protected int $lectureId;
    protected ?array $slideClicks;
    protected ?array $confusedTimestamps;

    public function __construct(int $lectureId, ?array $slideClicks = null, ?array $confusedTimestamps = null)
    {
        $this->lectureId = $lectureId;
        $this->slideClicks = $slideClicks;
        $this->confusedTimestamps = $confusedTimestamps;
    }

    private function resolveLocalFilePath(?string $rawPath): string
    {
        $raw = trim((string) ($rawPath ?? ''));
        if ($raw === '') {
            return '';
        }
        $candidates = [
            $raw,
            storage_path('app/public/' . ltrim($raw, '/\\')),
            storage_path('app/private/' . ltrim($raw, '/\\')),
            storage_path('app/' . ltrim($raw, '/\\')),
        ];
        foreach ($candidates as $cand) {
            if (file_exists($cand) && is_file($cand)) {
                return $cand;
            }
        }
        return $raw;
    }

    private function extractSlideNumberFromBlockId(?string $blockId): int
    {
        if (!$blockId) {
            return 1;
        }
        if (preg_match('/^(?:slide_|s)(\d+)_b(\d+)$/i', $blockId, $m)) {
            return max(1, (int) $m[1]);
        }
        return 1;
    }

    private function isMarkdownTableText(string $s): bool
    {
        $trimmed = trim($s);
        if (!str_contains($trimmed, "\n") || !str_starts_with($trimmed, '|')) {
            return false;
        }
        $lines = array_values(array_filter(array_map('trim', preg_split('/\r?\n/', $trimmed)), fn ($ln) => $ln !== ''));
        if (count($lines) < 2) {
            return false;
        }
        foreach ($lines as $ln) {
            if (!str_starts_with($ln, '|')) {
                return false;
            }
        }
        return (bool) preg_match('/^\|\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?$/', $lines[1]);
    }

    private function splitRawSlideTextPreservingTables(string $rawText): array
    {
        $rawLines = array_values(array_filter(array_map('trim', preg_split('/\r?\n/', $rawText)), fn ($ln) => $ln !== ''));
        $blocks = [];
        $count = count($rawLines);
        $i = 0;
        while ($i < $count) {
            if (str_starts_with($rawLines[$i], '|')) {
                $pipeGroup = [];
                $j = $i;
                while ($j < $count && str_starts_with($rawLines[$j], '|')) {
                    $pipeGroup[] = $rawLines[$j];
                    $j++;
                }
                if (count($pipeGroup) >= 2 && preg_match('/^\|\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?$/', $pipeGroup[1])) {
                    $blocks[] = implode("\n", $pipeGroup);
                    $i = $j;
                    continue;
                }
            }
            $blocks[] = $rawLines[$i];
            $i++;
        }
        return $blocks;
    }

    private function classifySlideBlockKind(string $text, int $blockIndex): string
    {
        $s = trim($text);
        if ($s === '') {
            return 'bullet';
        }
        if ($this->isMarkdownTableText($s)) {
            return 'table';
        }
        if (str_starts_with($s, '[Hình minh họa]')) {
            return 'bullet';
        }
        $hasUrl = (bool) preg_match('/https?:\/\/\S+|www\.\S+/i', $s);
        $isFirst = ($blockIndex === 1);

        if (!$hasUrl || str_contains($s, "\n")) {
            $isTsql = (bool) preg_match(
                '/^(?:ví\s+dụ\s*:\s*)?(?:DECLARE\s+@|SET\s+@\w+|SELECT\s+(?:@|TOP\s+\d+|\*|\w+\s+FROM\b|\w+\s*,)|INSERT\s+INTO\b|UPDATE\s+\w+\s+SET\b|DELETE\s+FROM\b|CREATE\s+(?:TABLE|PROC|PROCEDURE|FUNCTION|VIEW|TRIGGER|INDEX|DATABASE)\b|ALTER\s+TABLE\b|DROP\s+TABLE\b|BEGIN(?:\s+TRAN|\s+TRANSACTION|\s+TRY|\s+CATCH)?\s*;?$|END(?:\s+TRY|\s+CATCH)?\s*;?$|PRINT\s+(?:@|N\'|\'|\w+\())/iu',
                $s
            );
            $isProg = (bool) preg_match(
                '/^(?:#include\b|using\s+namespace\b|def\s+\w+\s*\(|class\s+\w+\s*[:\{\(]|import\s+[a-zA-Z_][\w\.]*$|from\s+[a-zA-Z_][\w\.]*\s+import\b|(?:if|while|for|switch)\s*\(|else\s*(?:\{|if\s*\(|return\b|:)|return\s+[^;]+;|[a-zA-Z_]\w*\s*\([^)]*\)\s*;|\}\s*\w*\s*;?$)/i',
                $s
            );
            $wordCount = count(preg_split('/\s+/', $s, -1, PREG_SPLIT_NO_EMPTY));
            $hasCodeEnding = str_ends_with($s, ';') || str_ends_with($s, '{') || str_ends_with($s, '}');
            $hasCodeOp = (bool) preg_match('/(?:==|!=|<=|>=|\+=|-=|\+\+|--|->|&&|\|\|)/', $s);
            if ($isTsql || $isProg || ($hasCodeEnding && $hasCodeOp && $wordCount < 12)) {
                return 'code';
            }
        }

        if (!$hasUrl) {
            $hasMathSym = (bool) preg_match('/[∑∫√±≤≥≠≈∞∂∇∈∉⊂⊆×÷]/u', $s);
            $hasMathFunc = (bool) preg_match('/\b(?:lim|log|ln|sin|cos|tan|argmax|argmin|max|min|sup|inf)\s*(?:_|\(|\^)|\b[fghpP]\([A-Za-z0-9,\|\s]+\)\s*=/u', $s);
            $weirdCount = preg_match_all('/[<>;:@^_`~#$*)]/', $s);
            $wordCount = count(preg_split('/\s+/', $s, -1, PREG_SPLIT_NO_EMPTY));
            $isGarbled = ($weirdCount >= 4 && $wordCount <= 5 && !$hasMathSym);
            if (!$isGarbled) {
                $hasEqMath = str_contains($s, '=') && $wordCount <= 14 && (bool) preg_match('/(?:[+\-*\/^²³Δπλθσαβ]|_[0-9a-zA-Z]|\([xi0-9,\+\-]+\)|\b[a-zA-ZΔ]\s*=)/u', $s);
                if ($hasMathSym || $hasMathFunc || $hasEqMath) {
                    if (!($isFirst && mb_strlen($s) < 60 && !str_contains($s, '='))) {
                        return 'formula';
                    }
                }
            }
        }

        return ($isFirst && mb_strlen($s) < 95) ? 'heading' : 'bullet';
    }

    public function handle(): void
    {
        $lecture = DB::table('lectures')->where('id', $this->lectureId)->first();
        if (!$lecture) {
            Log::error("ProcessLectureJob: Lecture #{$this->lectureId} not found");
            return;
        }

        $course = DB::table('courses')->where('id', $lecture->course_id)->first();
        $courseTitle = $course ? $course->name : 'Khóa học';

        $aiBaseUrl = env('AI_SERVICE_URL', 'http://127.0.0.1:8001');
        if (!str_contains($aiBaseUrl, '/api/v1')) {
            $aiBaseUrl = rtrim($aiBaseUrl, '/') . '/api/v1';
        }

        $webhookSecret = env('LARAVEL_WEBHOOK_SECRET', 'studyai_secret_token_2026');
        $appUrl = env('APP_URL', 'http://127.0.0.1:8000');
        $webhookUrl = rtrim($appUrl, '/') . "/api/v1/internal/lectures/{$this->lectureId}/progress";

        DB::table('lectures')->where('id', $this->lectureId)->update([
            'processing_status' => 'calling_ai_worker',
            'progress_percent' => 10,
            'updated_at' => now(),
        ]);

        $resolvedSlidePath = $this->resolveLocalFilePath($lecture->slide_file_path ?? '');
        $resolvedAudioPath = $this->resolveLocalFilePath($lecture->audio_file_path ?? '');
        $hasAudio = ($resolvedAudioPath !== '' && file_exists($resolvedAudioPath));

        try {
            $response = Http::timeout(1500)->post("{$aiBaseUrl}/pipeline/process-lecture", [
                'lecture_id' => $this->lectureId,
                'course_title' => $courseTitle,
                'slide_path' => $resolvedSlidePath,
                'audio_path' => $hasAudio ? $resolvedAudioPath : null,
                'language' => $lecture->language_mode ?? 'auto',
                'slide_clicks' => $this->slideClicks,
                'confused_timestamps_sec' => $this->confusedTimestamps,
                'progress_webhook_url' => $webhookUrl,
                'webhook_secret' => $webhookSecret,
            ]);

            if (!$response->successful()) {
                throw new \Exception("AI service failed with status {$response->status()}: " . $response->body());
            }

            $result = $response->json();
            $slides = $result['slides'] ?? [];
            $durationSec = (float) ($result['metadata']['duration_sec'] ?? 0.0);
            $pinnedTs = is_array($this->confusedTimestamps) ? array_map('floatval', $this->confusedTimestamps) : [];

            DB::transaction(function () use ($slides, $pinnedTs, $durationSec) {
                // Giữ lại các cờ "Chưa hiểu" & ghi chú sinh viên đã chỉnh sửa trực tiếp từ bảng tối giản
                $confusedByPageIdx = [];
                $confusedByPageText = [];
                $prevConfusedBlocks = DB::table('lecture_slide_blocks')
                    ->where('lecture_id', $this->lectureId)
                    ->where('is_confused', true)
                    ->get();
                foreach ($prevConfusedBlocks as $cb) {
                    $p = (int) $cb->slide_page;
                    $confusedByPageIdx["{$p}_" . ((int) $cb->block_index)] = true;
                    $normTxt = mb_strtolower(trim((string) $cb->original_slide_text));
                    if ($normTxt !== '') {
                        $confusedByPageText["{$p}_{$normTxt}"] = true;
                    }
                }

                $preservedUserNotes = [];
                $seenTexts = [];
                $editedInlineNotes = DB::table('inline_block_notes')
                    ->where('lecture_id', $this->lectureId)
                    ->where('is_edited_by_user', true)
                    ->get();
                foreach ($editedInlineNotes as $ein) {
                    $txt = trim((string) $ein->explanation_text);
                    if ($txt === '' || isset($seenTexts[$txt])) {
                        continue;
                    }
                    $seenTexts[$txt] = true;
                    $preservedUserNotes[] = [
                        'slide_number' => $this->extractSlideNumberFromBlockId($ein->block_id),
                        'block_id' => $ein->block_id,
                        'explanation_text' => $txt,
                        'category' => (string) ($ein->category ?? 'core_explanation'),
                        'raw_transcript' => (string) ($ein->raw_transcript ?: $txt),
                        'timestamp_start_sec' => (float) ($ein->timestamp_start_sec ?? 0.0),
                        'timestamp_end_sec' => (float) ($ein->timestamp_end_sec ?? 0.0),
                    ];
                }

                // Dọn dữ liệu cũ trước khi ghi mới
                DB::table('block_concept_highlights')->where('lecture_id', $this->lectureId)->delete();
                DB::table('inline_block_notes')->where('lecture_id', $this->lectureId)->delete();
                DB::table('lecture_slide_blocks')->where('lecture_id', $this->lectureId)->delete();
                Storage::disk('public')->deleteDirectory("slide_images/{$this->lectureId}");

                $hasImageCol = Schema::hasColumn('lecture_slide_blocks', 'image_url');
                $slideBlocksMap = [];

                foreach ($slides as $idx => $s) {
                    $slideNumber = (int) ($s['slide_number'] ?? ($idx + 1));
                    $rawText = (string) ($s['extracted_text'] ?? $s['raw_text'] ?? '');
                    $cleanedBullets = $s['cleaned_slide_bullets'] ?? [];
                    if (empty($cleanedBullets) && !empty($rawText)) {
                        $cleanedBullets = $this->splitRawSlideTextPreservingTables($rawText);
                    }

                    $blockIndex = 1;
                    $slideBlocksMap[$slideNumber] = [];
                    $captionBlockIds = [];
                    foreach ($cleanedBullets as $bText) {
                        $bTextStr = (string) $bText;
                        $blockId = "slide_{$slideNumber}_b{$blockIndex}";
                        $normBText = mb_strtolower(trim($bTextStr));
                        $wasConfused = isset($confusedByPageText["{$slideNumber}_{$normBText}"])
                            || isset($confusedByPageIdx["{$slideNumber}_{$blockIndex}"]);

                        $rowData = [
                            'lecture_id' => $this->lectureId,
                            'slide_page' => $slideNumber,
                            'block_index' => $blockIndex,
                            'block_id' => $blockId,
                            'kind' => $this->classifySlideBlockKind($bTextStr, $blockIndex),
                            'original_slide_text' => $bTextStr,
                            'is_confused' => $wasConfused,
                            'last_spoken_sec' => null,
                            'created_at' => now(),
                            'updated_at' => now(),
                        ];
                        if ($hasImageCol) {
                            $rowData['image_url'] = null;
                        }
                        DB::table('lecture_slide_blocks')->insert($rowData);
                        if (str_starts_with(trim($bTextStr), '[Hình minh họa]')) {
                            $captionBlockIds[] = $blockId;
                        }
                        $slideBlocksMap[$slideNumber][] = $blockId;
                        $blockIndex++;
                    }

                    // Lưu ảnh gốc đã nén JPEG từ slide vào storage/app/public/slide_images/{lectureId}/
                    $slideImages = is_array($s['images'] ?? null) ? $s['images'] : [];
                    foreach ($slideImages as $imgIdx => $imgObj) {
                        $b64 = (string) ($imgObj['jpeg_b64'] ?? '');
                        if ($b64 === '') {
                            continue;
                        }
                        $bin = base64_decode($b64, true);
                        if ($bin === false || $bin === '') {
                            continue;
                        }
                        $seq = $imgIdx + 1;
                        $storageRel = "slide_images/{$this->lectureId}/p{$slideNumber}_img{$seq}.jpg";
                        Storage::disk('public')->put($storageRel, $bin);
                        $publicRelUrl = "storage/{$storageRel}";

                        if ($hasImageCol) {
                            if (!empty($captionBlockIds)) {
                                $capBlockId = array_shift($captionBlockIds);
                                DB::table('lecture_slide_blocks')
                                    ->where('lecture_id', $this->lectureId)
                                    ->where('block_id', $capBlockId)
                                    ->update([
                                        'image_url' => $publicRelUrl,
                                        'kind' => 'image',
                                        'updated_at' => now(),
                                    ]);
                            } else {
                                $imgBlockId = "slide_{$slideNumber}_b{$blockIndex}";
                                DB::table('lecture_slide_blocks')->insert([
                                    'lecture_id' => $this->lectureId,
                                    'slide_page' => $slideNumber,
                                    'block_index' => $blockIndex,
                                    'block_id' => $imgBlockId,
                                    'kind' => 'image',
                                    'original_slide_text' => '',
                                    'image_url' => $publicRelUrl,
                                    'is_confused' => isset($confusedByPageIdx["{$slideNumber}_{$blockIndex}"]),
                                    'last_spoken_sec' => null,
                                    'created_at' => now(),
                                    'updated_at' => now(),
                                ]);
                                $slideBlocksMap[$slideNumber][] = $imgBlockId;
                                $blockIndex++;
                            }
                        }
                    }

                    $notes = $s['notes'] ?? [];
                    $totalBlocks = count($slideBlocksMap[$slideNumber]);
                    foreach ($notes as $n) {
                        $headline = (string) ($n['headline'] ?? '');
                        $content = (string) ($n['content'] ?? '');
                        $bulletContent = !empty($headline) ? "{$headline}: {$content}" : $content;
                        $evidenceQuote = (string) ($n['evidence_quote'] ?? '');
                        if ($evidenceQuote === '') {
                            $evidenceQuote = $bulletContent;
                        }
                        $startSec = (float) ($n['start_time_sec'] ?? 0.0);
                        $endSec = (float) ($n['end_time_sec'] ?? 0.0);
                        $category = substr((string) ($n['category'] ?? 'core_explanation'), 0, 40);

                        $validBlocks = $slideBlocksMap[$slideNumber] ?? [];
                        $targetBlockId = "slide_{$slideNumber}_b1";
                        $llmTarget = $n['target_block_id'] ?? null;
                        if ($llmTarget && in_array($llmTarget, $validBlocks, true)) {
                            $targetBlockId = $llmTarget;
                        } elseif ($totalBlocks > 1) {
                            $targetBlockId = $validBlocks[min(1, $totalBlocks - 1)];
                        } elseif ($totalBlocks === 1) {
                            $targetBlockId = $validBlocks[0];
                        }

                        DB::table('inline_block_notes')->insert([
                            'lecture_id' => $this->lectureId,
                            'block_id' => $targetBlockId,
                            'explanation_text' => $bulletContent,
                            'category' => $category ?: 'core_explanation',
                            'raw_transcript' => $evidenceQuote,
                            'timestamp_start_sec' => $startSec,
                            'timestamp_end_sec' => $endSec,
                            'novelty_score' => 0.85,
                            'jumped_non_linear' => false,
                            'is_edited_by_user' => false,
                            'created_at' => now(),
                            'updated_at' => now(),
                        ]);

                        if (!empty($pinnedTs) && ($startSec > 0.0 || $endSec > 0.0)) {
                            foreach ($pinnedTs as $tsVal) {
                                if ($tsVal >= ($startSec - 15.0) && $tsVal <= ($endSec + 15.0)) {
                                    DB::table('lecture_slide_blocks')
                                        ->where('lecture_id', $this->lectureId)
                                        ->where('block_id', $targetBlockId)
                                        ->update(['is_confused' => true, 'updated_at' => now()]);
                                    break;
                                }
                            }
                        }
                    }
                }

                // Khôi phục ghi chú sinh viên đã chỉnh sửa thủ công
                foreach ($preservedUserNotes as $un) {
                    $sNum = (int) $un['slide_number'];
                    $validBlocks = $slideBlocksMap[$sNum] ?? [];
                    $targetBlockId = "slide_{$sNum}_b1";
                    if (!empty($un['block_id']) && in_array($un['block_id'], $validBlocks, true)) {
                        $targetBlockId = $un['block_id'];
                    } elseif (count($validBlocks) > 1) {
                        $targetBlockId = $validBlocks[1];
                    } elseif (count($validBlocks) === 1) {
                        $targetBlockId = $validBlocks[0];
                    }

                    DB::table('inline_block_notes')->insert([
                        'lecture_id' => $this->lectureId,
                        'block_id' => $targetBlockId,
                        'explanation_text' => $un['explanation_text'],
                        'category' => $un['category'] ?: 'core_explanation',
                        'raw_transcript' => $un['raw_transcript'],
                        'timestamp_start_sec' => $un['timestamp_start_sec'],
                        'timestamp_end_sec' => $un['timestamp_end_sec'],
                        'novelty_score' => 0.95,
                        'jumped_non_linear' => false,
                        'is_edited_by_user' => true,
                        'created_at' => now()->subSeconds(5),
                        'updated_at' => now(),
                    ]);
                }

                $lectureUpdates = [
                    'processing_status' => 'completed',
                    'progress_percent' => 100,
                    'status' => 'completed',
                    'error_message' => null,
                    'updated_at' => now(),
                ];
                if ($durationSec > 0.0) {
                    $lectureUpdates['duration_sec'] = $durationSec;
                }
                DB::table('lectures')->where('id', $this->lectureId)->update($lectureUpdates);
            });

            if ($lecture->course_id) {
                try {
                    app(StudyAiUnifiedController::class)->syncLectureToMindmap(
                        (int) $lecture->course_id,
                        $this->lectureId,
                        true
                    );
                } catch (Throwable $mindmapEx) {
                    Log::warning("ProcessLectureJob: Mindmap sync skipped for Lecture #{$this->lectureId}: " . $mindmapEx->getMessage());
                }
            }

            Log::info("ProcessLectureJob: Successfully processed Lecture #{$this->lectureId}");
        } catch (Throwable $e) {
            Log::error("ProcessLectureJob failed for Lecture #{$this->lectureId}: " . $e->getMessage());

            DB::table('lectures')->where('id', $this->lectureId)->update([
                'processing_status' => 'failed',
                'status' => 'failed',
                'error_message' => $e->getMessage(),
                'updated_at' => now(),
            ]);

            throw $e;
        }
    }

    public function failed(Throwable $exception): void
    {
        Log::error("ProcessLectureJob completely failed for Lecture #{$this->lectureId}: " . $exception->getMessage());
        DB::table('lectures')->where('id', $this->lectureId)->update([
            'processing_status' => 'failed',
            'status' => 'failed',
            'error_message' => $exception->getMessage(),
            'updated_at' => now(),
        ]);
    }
}
