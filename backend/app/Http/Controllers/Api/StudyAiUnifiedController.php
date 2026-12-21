<?php

namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Log;
use Illuminate\Support\Facades\Schema;

class StudyAiUnifiedController extends Controller
{
    /**
     * =========================================================================
     * 1. KHO LƯU TRỮ SLIDE / TÀI LIỆU THEO MÔN (SLIDE VAULT)
     * =========================================================================
     */

    public function getSlideVault(int $courseId)
    {
        $vaults = DB::table('course_slide_vaults')
            ->where('course_id', $courseId)
            ->orderByDesc('id')
            ->get();

        $items = $vaults->map(function ($v) {
            return [
                'id' => (string) $v->id,
                'fileName' => (string) $v->file_name,
                'pageCount' => (int) $v->page_count,
                'file_path' => (string) $v->file_path,
                'created_at' => (string) $v->created_at,
            ];
        });

        return response()->json([
            'course_id' => $courseId,
            'slide_vault' => $items,
        ]);
    }

    public function uploadSlideToVault(Request $request, int $courseId)
    {
        @set_time_limit(300);

        $course = DB::table('courses')->where('id', $courseId)->first();
        if (!$course) {
            return response()->json(['error' => 'Course not found'], 404);
        }

        $request->validate([
            'slide_file' => 'required|file|max:102400',
        ]);

        $file = $request->file('slide_file');
        $origName = $file->getClientOriginalName();
        $mime = $file->getClientMimeType() ?: 'application/pdf';

        $storedPath = $file->store('slides', 'public');
        $aiUrl = env('AI_SERVICE_URL', 'http://127.0.0.1:8001');
        $pageCount = 1;
        $parsedBlocks = [];

        try {
            $response = Http::timeout(180)
                ->attach('slide_file', fopen($file->getRealPath(), 'r'), $origName)
                ->post("{$aiUrl}/ai/parse-slide-blocks");

            if ($response->successful()) {
                $data = $response->json();
                $pageCount = $data['page_count'] ?? 1;
                $parsedBlocks = $data['blocks'] ?? [];
            }
        } catch (\Exception $e) {
            Log::warning('AI parse-slide-blocks failed, fallback: ' . $e->getMessage());
        }

        $vaultId = DB::table('course_slide_vaults')->insertGetId([
            'course_id' => $courseId,
            'file_name' => $origName,
            'file_path' => $storedPath,
            'mime_type' => $mime,
            'page_count' => $pageCount,
            'parsed_blocks_json' => json_encode($parsedBlocks),
            'created_at' => now(),
            'updated_at' => now(),
        ]);

        try {
            $cleanBranchTitle = preg_replace('/\.(pdf|pptx?|docx?|txt|md)$/iu', '', (string) $origName) ?: (string) $origName;
            $this->upsertMindmapBranchFromBlocks(
                $courseId,
                null,
                $vaultId,
                $cleanBranchTitle,
                is_array($parsedBlocks) ? $parsedBlocks : [],
                true
            );
        } catch (\Throwable $e) {
            Log::warning("Mindmap auto-append failed for vault #{$vaultId}: " . $e->getMessage());
        }

        return response()->json([
            'id' => (string) $vaultId,
            'course_id' => $courseId,
            'fileName' => $origName,
            'pageCount' => $pageCount,
            'file_path' => $storedPath,
            'blocks' => $parsedBlocks,
        ], 201);
    }

    /**
     * =========================================================================
     * 2. VỞ GHI CHÉP INLINE, AUDIO (HTTP 206) & XUẤT MARKDOWN
     * =========================================================================
     */

    public function toggleConfusedBlock(Request $request, int $lectureId, string $blockId)
    {
        $block = DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->where('block_id', $blockId)
            ->first();

        if (!$block) {
            return response()->json(['error' => 'Block not found'], 404);
        }

        $newConfused = !$block->is_confused;
        DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->where('block_id', $blockId)
            ->update(['is_confused' => $newConfused, 'updated_at' => now()]);

        return response()->json([
            'block_id' => $blockId,
            'is_confused' => (bool) $newConfused,
        ]);
    }

    public function getLectureInlineNotes(int $lectureId)
    {
        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['error' => 'Lecture not found'], 404);
        }

        $blocks = DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->orderBy('slide_page')
            ->orderBy('block_index')
            ->get();

        $inlineNotes = DB::table('inline_block_notes')
            ->where('lecture_id', $lectureId)
            ->orderBy('timestamp_start_sec')
            ->orderBy('id')
            ->get()
            ->groupBy('block_id');

        $highlights = DB::table('block_concept_highlights')
            ->where('lecture_id', $lectureId)
            ->get()
            ->groupBy('block_id');

        $byPage = $blocks->groupBy('slide_page');
        $pages = [];

        $formatMmSs = function (float $sec): string {
            $total = max(0, (int) floor($sec));
            return sprintf('%02d:%02d', intdiv($total, 60), $total % 60);
        };

        foreach ($byPage as $pageNum => $bList) {
            $firstBlock = $bList->first();
            $pageTitle = ($firstBlock && $firstBlock->kind === 'heading')
                ? $firstBlock->original_slide_text
                : "Trang {$pageNum}";

            $pageNoteStartMin = null;
            $pageNoteEndMax = null;

            $pageBlocks = $bList->map(function ($b) use ($inlineNotes, $highlights, &$pageNoteStartMin, &$pageNoteEndMax) {
                $notes = ($inlineNotes->get($b->block_id) ?? collect())->map(function ($n) use (&$pageNoteStartMin, &$pageNoteEndMax) {
                    $startSec = (float) $n->timestamp_start_sec;
                    $endSec = (float) ($n->timestamp_end_sec ?? $startSec);
                    $min = floor($startSec / 60);
                    $sec = floor($startSec % 60);
                    if ($startSec > 0.0 || $endSec > 0.0) {
                        $pageNoteStartMin = ($pageNoteStartMin === null) ? $startSec : min($pageNoteStartMin, $startSec);
                        $pageNoteEndMax = ($pageNoteEndMax === null) ? max($startSec, $endSec) : max($pageNoteEndMax, $startSec, $endSec);
                    }
                    return [
                        'id' => (string) $n->id,
                        'explanationText' => $n->explanation_text,
                        'timestampSec' => $startSec,
                        'timestampLabel' => sprintf('%02d:%02d', $min, $sec),
                        'category' => (string) ($n->category ?? 'core_explanation'),
                        'evidenceQuote' => (string) ($n->raw_transcript ?? ''),
                        'isEdited' => (bool) ($n->is_edited_by_user ?? false),
                    ];
                })->values();

                $hl = ($highlights->get($b->block_id) ?? collect())->map(function ($h) {
                    return [
                        'term' => $h->term,
                        'sourceType' => $h->source_type === 'previous_lecture' ? 'PREVIOUS_LECTURE' : 'ACADEMIC_INTERNET',
                        'sourceLabel' => $h->source_label,
                        'explanation' => $h->explanation,
                    ];
                })->values();

                return [
                    'blockId' => $b->block_id,
                    'kind' => $b->kind,
                    'originalSlideText' => $b->original_slide_text,
                    'isCurrentlySpoken' => false,
                    'isMarkedConfused' => (bool) $b->is_confused,
                    'inlineNotes' => $notes,
                    'highlights' => $hl,
                ];
            })->values();

            $pInt = (int) $pageNum;
            $timeRangeLabel = '';
            if ($pageNoteStartMin !== null && $pageNoteEndMax !== null && ($pageNoteStartMin > 0.0 || $pageNoteEndMax > 0.0)) {
                $startStr = $formatMmSs($pageNoteStartMin);
                $endStr = $formatMmSs($pageNoteEndMax);
                $timeRangeLabel = ($pageNoteEndMax > $pageNoteStartMin && $endStr !== $startStr)
                    ? "{$startStr} – {$endStr}"
                    : $startStr;
            }

            $pages[] = [
                'pageNumber' => $pInt,
                'slideTitle' => $pageTitle,
                'timeRangeLabel' => $timeRangeLabel,
                'blocks' => $pageBlocks,
            ];
        }

        $generalNotes = ($inlineNotes->get(null) ?? collect())->map(function ($n) {
            return [
                'id' => (string) $n->id,
                'explanationText' => $n->explanation_text,
                'timestampSec' => (float) $n->timestamp_start_sec,
            ];
        })->values();

        return response()->json([
            'lecture_id' => $lectureId,
            'title' => $lecture->title,
            'pages' => $pages,
            'general_notes' => $generalNotes,
        ]);
    }

    public function streamLectureAudio(int $lectureId)
    {
        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture || empty($lecture->audio_file_path)) {
            return response()->json(['message' => 'Không tìm thấy file âm thanh của bài giảng.'], 404);
        }

        $rawPath = (string) $lecture->audio_file_path;
        $resolvedPath = null;
        $candidates = [
            $rawPath,
            storage_path('app/private/' . ltrim($rawPath, '/\\')),
            storage_path('app/public/' . ltrim($rawPath, '/\\')),
            storage_path('app/' . ltrim($rawPath, '/\\')),
        ];
        foreach ($candidates as $cand) {
            if ($cand && file_exists($cand) && is_file($cand)) {
                $resolvedPath = $cand;
                break;
            }
        }

        if (!$resolvedPath) {
            return response()->json(['message' => 'File âm thanh không tồn tại trên máy chủ.'], 404);
        }

        $ext = strtolower(pathinfo($resolvedPath, PATHINFO_EXTENSION));
        $mime = match ($ext) {
            'm4a', 'mp4' => 'audio/mp4',
            'mp3' => 'audio/mpeg',
            'wav' => 'audio/wav',
            'ogg' => 'audio/ogg',
            'aac' => 'audio/aac',
            'webm' => 'audio/webm',
            '3gp' => 'audio/3gpp',
            'flac' => 'audio/flac',
            'amr' => 'audio/amr',
            default => 'application/octet-stream',
        };

        // BinaryFileResponse của Symfony/Laravel tự xử lý HTTP Range (206 Partial Content)
        return response()->file($resolvedPath, [
            'Content-Type' => $mime,
            'Accept-Ranges' => 'bytes',
        ]);
    }

    public function updateInlineNote(Request $request, int $noteId)
    {
        $validated = $request->validate([
            'explanation_text' => 'required|string|max:2000',
        ]);

        $note = DB::table('inline_block_notes')->where('id', $noteId)->first();
        if (!$note) {
            return response()->json(['message' => 'Không tìm thấy ghi chú.'], 404);
        }

        $newText = trim($validated['explanation_text']);

        DB::table('inline_block_notes')
            ->where('id', $noteId)
            ->update([
                'explanation_text' => $newText,
                'is_edited_by_user' => true,
                'updated_at' => now(),
            ]);

        return response()->json([
            'id' => (string) $noteId,
            'lecture_id' => (int) $note->lecture_id,
            'block_id' => $note->block_id,
            'explanationText' => $newText,
            'is_edited_by_user' => true,
        ]);
    }

    public function deleteInlineNote(int $noteId)
    {
        $note = DB::table('inline_block_notes')->where('id', $noteId)->first();
        if (!$note) {
            return response()->json(['message' => 'Không tìm thấy ghi chú.'], 404);
        }

        DB::table('inline_block_notes')->where('id', $noteId)->delete();

        return response()->json([
            'deleted' => true,
            'id' => (string) $noteId,
        ]);
    }

    public function exportLectureMarkdown(int $lectureId)
    {
        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['message' => 'Không tìm thấy bài giảng.'], 404);
        }

        $course = DB::table('courses')->where('id', $lecture->course_id)->first();
        $courseName = $course ? $course->name : "Môn học #{$lecture->course_id}";

        $blocks = DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->orderBy('slide_page')
            ->orderBy('block_index')
            ->get();

        $inlineNotes = DB::table('inline_block_notes')
            ->where('lecture_id', $lectureId)
            ->orderBy('timestamp_start_sec')
            ->get()
            ->groupBy('block_id');

        $lines = [];
        $lines[] = "# {$lecture->title}";
        $lines[] = "";
        $lines[] = "- **Môn học:** {$courseName}";
        if ($course && !empty($course->lecturer)) {
            $lines[] = "- **Giảng viên:** {$course->lecturer}";
        }
        $lines[] = "- **Xuất lúc:** " . now()->format('d/m/Y H:i');
        $lines[] = "";
        $lines[] = "---";
        $lines[] = "";

        $formatTs = function (float $sec): string {
            $s = max(0, (int) floor($sec));
            return sprintf('%02d:%02d', intdiv($s, 60), $s % 60);
        };

        foreach ($blocks->groupBy('slide_page') as $pageNum => $pageBlocks) {
            $lines[] = "## Trang {$pageNum}";
            $lines[] = "";
            foreach ($pageBlocks as $b) {
                $confusedTag = $b->is_confused ? ' **[Cần xem lại]**' : '';
                $text = trim((string) $b->original_slide_text);
                if ($b->kind === 'heading') {
                    $lines[] = "### {$text}{$confusedTag}";
                } elseif ($b->kind === 'formula') {
                    $lines[] = "- `{$text}`{$confusedTag}";
                } else {
                    $lines[] = "- {$text}{$confusedTag}";
                }

                $bNotes = $inlineNotes->get($b->block_id) ?? collect();
                foreach ($bNotes as $n) {
                    $startSec = (float) $n->timestamp_start_sec;
                    $exp = trim((string) $n->explanation_text);
                    $lines[] = $startSec > 0.0
                        ? "  > **[{$formatTs($startSec)}]** {$exp}"
                        : "  > {$exp}";
                }
            }
            $lines[] = "";
        }

        $generalNotes = $inlineNotes->get(null) ?? collect();
        if ($generalNotes->isNotEmpty()) {
            $lines[] = "## Ghi chú bổ sung";
            $lines[] = "";
            foreach ($generalNotes as $gn) {
                $startSec = (float) $gn->timestamp_start_sec;
                $exp = trim((string) $gn->explanation_text);
                $lines[] = $startSec > 0.0
                    ? "> **[{$formatTs($startSec)}]** {$exp}"
                    : "> {$exp}";
            }
            $lines[] = "";
        }

        $markdown = implode("\n", $lines);
        return response($markdown, 200, [
            'Content-Type' => 'text/markdown; charset=utf-8',
            'Content-Disposition' => "attachment; filename=\"lecture_{$lectureId}_notes.md\"",
        ]);
    }

    public function getCourseLectures(int $courseId = 1)
    {
        $slideCounts = DB::table('lecture_slide_blocks')
            ->select('lecture_id', DB::raw('COUNT(DISTINCT slide_page) as count'))
            ->groupBy('lecture_id')
            ->pluck('count', 'lecture_id');

        $lectures = DB::table('lectures')
            ->where('course_id', $courseId)
            ->where('status', '!=', 'failed')
            ->orderByDesc('id')
            ->get([
                'id',
                'title',
                DB::raw('COALESCE(duration_sec, 0) as duration_sec'),
                'status',
            ]);

        $result = $lectures->map(function ($lec) use ($slideCounts) {
            return [
                'id'                 => (int) $lec->id,
                'title'              => (string) $lec->title,
                'total_duration_sec' => (float) $lec->duration_sec,
                'status'             => (string) $lec->status,
                'slide_count'        => (int) ($slideCounts[$lec->id] ?? 0),
            ];
        })->values();

        return response()->json([
            'course_id' => $courseId,
            'lectures'  => $result,
        ]);
    }

    /**
     * =========================================================================
     * 5. MINDMAP TRI THỨC 3 CẤP & ĐỒNG BỘ TỰ MỌC NHÁNH KHI THÊM SLIDE
     * =========================================================================
     */
    private function normalizeMindmapBranchBase(string $raw): string
    {
        $clean = preg_replace('/\.(pdf|pptx?)$/iu', '', trim($raw));
        $clean = preg_replace('/^Bài\s*#?\d+\s*[•:\-–]\s*/iu', '', (string) $clean);
        return mb_strtolower(trim((string) $clean));
    }

    private function extractMindmapConceptsFromBlocks(array $blocks, array $slideTimestamps = []): array
    {
        $byPage = [];
        foreach ($blocks as $b) {
            if (!is_array($b)) {
                continue;
            }
            $pNum = max(1, (int) ($b['slide_page'] ?? 1));
            $txt = trim((string) ($b['text'] ?? $b['original_slide_text'] ?? ''));
            if ($txt === '') {
                continue;
            }
            $byPage[$pNum][] = [
                'kind' => (string) ($b['kind'] ?? 'bullet'),
                'text' => $txt,
            ];
        }
        ksort($byPage);
        if (empty($byPage)) {
            return [];
        }

        $skipExactOrPrefix = [
            'nội dung', 'mục lục', 'agenda', 'today', 'topics', 'outline',
            'contents', 'table of contents', 'thank you', 'cảm ơn', 'q&a', 'hỏi đáp',
        ];

        $pageEntries = [];
        foreach ($byPage as $pageNum => $items) {
            $heading = null;
            foreach ($items as $it) {
                if ($it['kind'] === 'heading') {
                    $heading = $it['text'];
                    break;
                }
            }
            if ($heading === null) {
                $heading = $items[0]['text'];
            }
            $headingClean = trim((string) preg_replace('/^(?:Slide|Trang)\s+\d+\s*[:\-–]\s*/iu', '', $heading));
            if ($headingClean === '') {
                $headingClean = "Trang {$pageNum}";
            }

            $headingLower = mb_strtolower($headingClean);
            $isOverviewOrEnding = false;
            foreach ($skipExactOrPrefix as $kw) {
                if ($headingLower === $kw || str_starts_with($headingLower, $kw . ':') || str_starts_with($headingLower, $kw . ' ')) {
                    $isOverviewOrEnding = true;
                    break;
                }
            }
            // Bỏ qua trang bìa (Slide 1 nếu toàn thông tin môn học / giảng viên và có từ >= 3 trang)
            if ($pageNum === 1 && count($byPage) >= 3 && (str_contains($headingLower, 'bài giảng') || str_contains($headingLower, 'giảng viên') || count($items) <= 2)) {
                $isOverviewOrEnding = true;
            }

            $bullets = [];
            foreach ($items as $it) {
                $line = trim((string) $it['text']);
                if ($line === '' || $line === $heading) {
                    continue;
                }
                $bullets[] = mb_substr($line, 0, 120);
                if (count($bullets) >= 2) {
                    break;
                }
            }
            $summary = !empty($bullets) ? implode(' • ', $bullets) : $headingClean;
            $mergeKey = mb_strtolower(trim((string) preg_replace('/\s*\(\d+\)\s*$/u', '', $headingClean)));

            $pageEntries[] = [
                'page' => $pageNum,
                'title' => mb_substr($headingClean, 0, 120),
                'merge_key' => $mergeKey ?: "page_{$pageNum}",
                'summary' => mb_substr($summary, 0, 220),
                'timestamp_sec' => (int) round((float) ($slideTimestamps[$pageNum] ?? 0)),
                'skip' => $isOverviewOrEnding,
            ];
        }

        $filtered = array_values(array_filter($pageEntries, fn ($e) => !$e['skip']));
        if (empty($filtered)) {
            $filtered = $pageEntries;
        }

        // Gộp các trang liên tiếp trùng chủ đề (VD: Slide 3–4)
        $merged = [];
        foreach ($filtered as $entry) {
            $lastIdx = count($merged) - 1;
            if ($lastIdx >= 0 && $merged[$lastIdx]['merge_key'] === $entry['merge_key']) {
                $prev = $merged[$lastIdx];
                $prev['end_page'] = $entry['page'];
                $prev['slide_ref'] = ($prev['start_page'] === $entry['page'])
                    ? "Slide {$prev['start_page']}"
                    : "Slide {$prev['start_page']}–{$entry['page']}";
                if ($prev['timestamp_sec'] === 0 && $entry['timestamp_sec'] > 0) {
                    $prev['timestamp_sec'] = $entry['timestamp_sec'];
                }
                if (mb_strlen($prev['summary']) < 120 && $entry['summary'] !== $prev['title']) {
                    $prev['summary'] = mb_substr($prev['summary'] . ' • ' . $entry['summary'], 0, 220);
                }
                $merged[$lastIdx] = $prev;
            } else {
                $merged[] = [
                    'title' => $entry['title'],
                    'start_page' => $entry['page'],
                    'end_page' => $entry['page'],
                    'slide_ref' => "Slide {$entry['page']}",
                    'slide_number' => $entry['page'],
                    'timestamp_sec' => $entry['timestamp_sec'],
                    'summary' => $entry['summary'],
                    'merge_key' => $entry['merge_key'],
                ];
            }
        }

        // Giới hạn tối đa 8 khái niệm đại diện mỗi nhánh để Mindmap rõ thoáng
        if (count($merged) > 8) {
            $merged = array_slice($merged, 0, 8);
        }
        return $merged;
    }

    public function upsertMindmapBranchFromBlocks(
        int $courseId,
        ?int $lectureId,
        ?int $vaultSlideId,
        string $title,
        array $blocks,
        bool $isNewlyAdded = true,
        array $slideTimestamps = []
    ): ?int {
        if (!Schema::hasTable('course_mindmap_branches') || !Schema::hasTable('course_mindmap_leaves')) {
            return null;
        }

        $concepts = $this->extractMindmapConceptsFromBlocks($blocks, $slideTimestamps);
        if (empty($concepts)) {
            $concepts = [[
                'title' => mb_substr(trim($title) ?: 'Nội dung chính', 0, 120),
                'slide_ref' => 'Slide 1',
                'slide_number' => 1,
                'timestamp_sec' => (int) round((float) ($slideTimestamps[1] ?? 0)),
                'summary' => trim($title) ?: 'Tài liệu mới nạp cho môn học',
            ]];
        }

        return $this->upsertMindmapBranchConcepts(
            $courseId,
            $lectureId,
            $vaultSlideId,
            $title,
            $concepts,
            $isNewlyAdded
        );
    }

    private function upsertMindmapBranchConcepts(
        int $courseId,
        ?int $lectureId,
        ?int $vaultSlideId,
        string $title,
        array $concepts,
        bool $isNewlyAdded
    ): ?int {
        if (!Schema::hasTable('course_mindmap_branches') || !Schema::hasTable('course_mindmap_leaves')) {
            return null;
        }

        $tones = ['TEAL', 'COBALT', 'AMBER', 'VIOLET', 'ROSE'];
        $branchKey = $lectureId !== null
            ? "lecture_{$lectureId}"
            : ($vaultSlideId !== null ? "vault_{$vaultSlideId}" : 'custom_' . substr(md5($title), 0, 10));

        $existingBranch = DB::table('course_mindmap_branches')
            ->where('course_id', $courseId)
            ->where('branch_key', $branchKey)
            ->first();

        // Nếu bài giảng vừa tạo khớp tên với nhánh vault cũ chưa gắn lecture -> nâng cấp nhánh vault lên lecture
        if (!$existingBranch && $lectureId !== null) {
            $normTarget = $this->normalizeMindmapBranchBase($title);
            $vaultCandidates = DB::table('course_mindmap_branches')
                ->where('course_id', $courseId)
                ->whereNull('lecture_id')
                ->get();
            foreach ($vaultCandidates as $vc) {
                if ($normTarget !== '' && $this->normalizeMindmapBranchBase((string) $vc->title) === $normTarget) {
                    $existingBranch = $vc;
                    break;
                }
            }
        }

        $cleanTitle = mb_substr(trim($title), 0, 220);
        if ($existingBranch) {
            $branchId = (int) $existingBranch->id;
            DB::table('course_mindmap_branches')
                ->where('id', $branchId)
                ->update([
                    'lecture_id' => $lectureId ?? $existingBranch->lecture_id,
                    'vault_slide_id' => $vaultSlideId ?? $existingBranch->vault_slide_id,
                    'branch_key' => $branchKey,
                    'title' => $cleanTitle,
                    'is_newly_added' => $isNewlyAdded ? true : (bool) $existingBranch->is_newly_added,
                    'updated_at' => now(),
                ]);
        } else {
            $existingCount = DB::table('course_mindmap_branches')
                ->where('course_id', $courseId)
                ->count();
            $tone = $tones[$existingCount % count($tones)];
            $branchId = (int) DB::table('course_mindmap_branches')->insertGetId([
                'course_id' => $courseId,
                'lecture_id' => $lectureId,
                'vault_slide_id' => $vaultSlideId,
                'branch_key' => $branchKey,
                'title' => $cleanTitle,
                'tone' => $tone,
                'is_newly_added' => $isNewlyAdded,
                'sort_order' => $existingCount + 1,
                'created_at' => now(),
                'updated_at' => now(),
            ]);
        }

        $existingLeaves = DB::table('course_mindmap_leaves')
            ->where('branch_id', $branchId)
            ->get()
            ->keyBy('slug');

        $seenSlugs = [];
        foreach ($concepts as $idx => $c) {
            $cTitle = trim((string) ($c['title'] ?? ''));
            if ($cTitle === '') {
                continue;
            }
            $sNum = max(1, (int) ($c['slide_number'] ?? 1));
            $sRef = trim((string) ($c['slide_ref'] ?? "Slide {$sNum}"));
            $tsSec = max(0, (int) ($c['timestamp_sec'] ?? 0));
            $summary = trim((string) ($c['summary'] ?? $cTitle));
            $slugBase = substr(preg_replace('/[^a-z0-9]+/', '-', mb_strtolower($cTitle)) ?: 'concept', 0, 80);
            $slug = trim("{$slugBase}-s{$sNum}-{$idx}", '-');
            if ($slug === '') {
                $slug = "concept-{$sNum}-{$idx}";
            }
            $seenSlugs[] = $slug;

            $prevLeaf = $existingLeaves->get($slug);
            $isMastered = $prevLeaf ? (bool) $prevLeaf->is_mastered : false;

            DB::table('course_mindmap_leaves')->updateOrInsert(
                ['branch_id' => $branchId, 'slug' => $slug],
                [
                    'course_id' => $courseId,
                    'lecture_id' => $lectureId,
                    'title' => mb_substr($cTitle, 0, 220),
                    'slide_ref' => mb_substr($sRef, 0, 64),
                    'slide_number' => $sNum,
                    'timestamp_sec' => $tsSec,
                    'summary' => $summary,
                    'is_mastered' => $isMastered,
                    'sort_order' => $idx + 1,
                    'updated_at' => now(),
                    'created_at' => $prevLeaf ? $prevLeaf->created_at : now(),
                ]
            );
        }

        if (!empty($seenSlugs)) {
            DB::table('course_mindmap_leaves')
                ->where('branch_id', $branchId)
                ->whereNotIn('slug', $seenSlugs)
                ->delete();
        }

        return $branchId;
    }

    public function syncLectureToMindmap(int $courseId, int $lectureId, bool $isNewlyAdded = false): ?int
    {
        if (!Schema::hasTable('course_mindmap_branches') || !Schema::hasTable('course_mindmap_leaves')) {
            return null;
        }
        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return null;
        }

        $blocksRows = DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->orderBy('slide_page')
            ->orderBy('block_index')
            ->get();

        $blocks = [];
        foreach ($blocksRows as $b) {
            $blocks[] = [
                'slide_page' => (int) $b->slide_page,
                'kind' => (string) $b->kind,
                'text' => (string) $b->original_slide_text,
            ];
        }

        $slideTimestamps = [];
        $blockPageMap = $blocksRows->pluck('slide_page', 'block_id');
        $inlineNoteRows = DB::table('inline_block_notes')
            ->where('lecture_id', $lectureId)
            ->where('timestamp_start_sec', '>', 0)
            ->get();
        foreach ($inlineNoteRows as $in) {
            $p = (int) ($blockPageMap[$in->block_id] ?? 0);
            if ($p <= 0 && preg_match('/(?:slide_|s)(\d+)/i', (string) $in->block_id, $m)) {
                $p = (int) $m[1];
            }
            if ($p > 0) {
                $sec = (int) floor((float) $in->timestamp_start_sec);
                $slideTimestamps[$p] = isset($slideTimestamps[$p]) ? min($slideTimestamps[$p], $sec) : $sec;
            }
        }

        $rawTitle = trim((string) ($lecture->title ?: "Bài giảng #{$lectureId}"));
        $rawTitle = preg_replace('/\.(pdf|pptx?|docx?|txt|md)$/iu', '', $rawTitle) ?: $rawTitle;
        $branchTitle = preg_match('/^Bài\s*#?\d+/iu', $rawTitle)
            ? $rawTitle
            : "Bài #{$lectureId} • {$rawTitle}";

        return $this->upsertMindmapBranchFromBlocks(
            $courseId,
            $lectureId,
            null,
            $branchTitle,
            $blocks,
            $isNewlyAdded,
            $slideTimestamps
        );
    }

    public function getCourseMindmap(int $courseId)
    {
        $course = DB::table('courses')->where('id', $courseId)->first();
        if (!$course) {
            return response()->json(['error' => 'Course not found'], 404);
        }

        if (!Schema::hasTable('course_mindmap_branches') || !Schema::hasTable('course_mindmap_leaves')) {
            return response()->json([
                'course_id' => $courseId,
                'course_name' => (string) $course->name,
                'branches' => [],
            ]);
        }

        // Đồng bộ lần đầu mọi bài giảng / kho slide chưa có nhánh trong Mindmap (không bật cờ MỚI cho dữ liệu cũ)
        $existingKeys = DB::table('course_mindmap_branches')
            ->where('course_id', $courseId)
            ->pluck('branch_key')
            ->flip();

        $lectures = DB::table('lectures')
            ->where('course_id', $courseId)
            ->where('status', '!=', 'failed')
            ->orderBy('id')
            ->get();

        $syncedNormTitles = [];
        foreach ($lectures as $lec) {
            $syncedNormTitles[$this->normalizeMindmapBranchBase((string) $lec->title)] = true;
            if (!$existingKeys->has("lecture_{$lec->id}")) {
                $this->syncLectureToMindmap($courseId, (int) $lec->id, false);
            }
        }

        $vaults = DB::table('course_slide_vaults')
            ->where('course_id', $courseId)
            ->orderBy('id')
            ->get();
        foreach ($vaults as $v) {
            $baseTitle = preg_replace('/\.(pdf|pptx?)$/iu', '', (string) $v->file_name) ?: (string) $v->file_name;
            $normVault = $this->normalizeMindmapBranchBase($baseTitle);
            if (isset($syncedNormTitles[$normVault])) {
                continue;
            }
            if (!$existingKeys->has("vault_{$v->id}")) {
                $blocks = json_decode($v->parsed_blocks_json ?? '[]', true);
                $this->upsertMindmapBranchFromBlocks(
                    $courseId,
                    null,
                    (int) $v->id,
                    $baseTitle,
                    is_array($blocks) ? $blocks : [],
                    false
                );
            }
        }

        $branches = DB::table('course_mindmap_branches')
            ->where('course_id', $courseId)
            ->orderBy('sort_order')
            ->orderBy('id')
            ->get();

        $leavesByBranch = DB::table('course_mindmap_leaves')
            ->where('course_id', $courseId)
            ->orderBy('sort_order')
            ->orderBy('id')
            ->get()
            ->groupBy('branch_id');

        $payloadBranches = $branches->map(function ($br) use ($leavesByBranch) {
            $leaves = ($leavesByBranch->get($br->id) ?? collect())->map(function ($lf) use ($br) {
                return [
                    'id' => (string) $lf->id,
                    'title' => (string) $lf->title,
                    'slide_ref' => (string) $lf->slide_ref,
                    'lecture_id' => (int) ($lf->lecture_id ?? $br->lecture_id ?? 0),
                    'slide_number' => (int) $lf->slide_number,
                    'timestamp_sec' => (int) $lf->timestamp_sec,
                    'summary' => (string) ($lf->summary ?? ''),
                    'is_mastered' => (bool) $lf->is_mastered,
                ];
            })->values();

            return [
                'id' => (string) $br->id,
                'lecture_id' => (int) ($br->lecture_id ?? 0),
                'vault_slide_id' => $br->vault_slide_id ? (int) $br->vault_slide_id : null,
                'title' => (string) $br->title,
                'tone' => (string) ($br->tone ?: 'TEAL'),
                'is_newly_added' => (bool) $br->is_newly_added,
                'leaves' => $leaves,
            ];
        })->values();

        return response()->json([
            'course_id' => $courseId,
            'course_name' => (string) $course->name,
            'branches' => $payloadBranches,
        ]);
    }

    public function markMindmapBranchSeen(int $branchId)
    {
        if (!Schema::hasTable('course_mindmap_branches')) {
            return response()->json(['error' => 'Mindmap table missing'], 404);
        }
        $branch = DB::table('course_mindmap_branches')->where('id', $branchId)->first();
        if (!$branch) {
            return response()->json(['error' => 'Branch not found'], 404);
        }

        DB::table('course_mindmap_branches')
            ->where('id', $branchId)
            ->update([
                'is_newly_added' => false,
                'updated_at' => now(),
            ]);

        return response()->json([
            'id' => (string) $branchId,
            'is_newly_added' => false,
        ]);
    }

    public function toggleMindmapLeafMastery(int $leafId)
    {
        if (!Schema::hasTable('course_mindmap_leaves')) {
            return response()->json(['error' => 'Mindmap table missing'], 404);
        }
        $leaf = DB::table('course_mindmap_leaves')->where('id', $leafId)->first();
        if (!$leaf) {
            return response()->json(['error' => 'Leaf not found'], 404);
        }

        $nextMastered = !((bool) $leaf->is_mastered);
        DB::table('course_mindmap_leaves')
            ->where('id', $leafId)
            ->update([
                'is_mastered' => $nextMastered,
                'updated_at' => now(),
            ]);

        return response()->json([
            'id' => (string) $leafId,
            'is_mastered' => $nextMastered,
        ]);
    }

    /**
     * =========================================================================
     * 6. TỪ ĐIỂN SỐNG TOÀN TRÌNH (TRA CỨU BÔI ĐEN & KHO ĐÃ LƯU - MÀN HÌNH 4)
     * =========================================================================
     */
    private function buildTrustedSourcesFallback(string $term, string $surrounding, string $courseTitle): array
    {
        $combined = mb_strtolower("{$term} {$surrounding} {$courseTitle}");
        $encoded = urlencode($term);
        $sources = [];

        if (preg_match('/(sql|tsql|t-sql|trancount|declare|select|stored|trigger|transaction|varchar|datetime)/i', $combined)) {
            $sources[] = [
                'domain' => 'Microsoft Learn',
                'badge' => 'Tài liệu chính thức',
                'title' => "{$term} (Transact-SQL) — SQL Server Docs",
                'excerpt' => "Tài liệu kỹ thuật chính thức của Microsoft về cú pháp và hành vi của {$term} trong SQL Server / T-SQL.",
                'url' => "https://learn.microsoft.com/en-us/search/?terms={$encoded}&scope=SQL",
            ];
        }
        if (preg_match('/(postgres|psql|pg_|jsonb|mvcc|vacuum)/i', $combined)) {
            $sources[] = [
                'domain' => 'PostgreSQL Docs',
                'badge' => 'Tài liệu chính thức',
                'title' => "{$term} — PostgreSQL Documentation",
                'excerpt' => "Đặc tả kỹ thuật và ví dụ truy vấn cho {$term} trong PostgreSQL.",
                'url' => "https://www.postgresql.org/search/?q={$encoded}",
            ];
        }
        if (preg_match('/(injection|xss|csrf|auth|token|owasp|hash|encrypt|jwt|security|bảo mật|mã hóa)/iu', $combined)) {
            $sources[] = [
                'domain' => 'OWASP Foundation',
                'badge' => 'Chuẩn bảo mật',
                'title' => "{$term} — OWASP Cheat Sheet Series",
                'excerpt' => "Khuyến nghị phòng chống lỗ hổng và chuẩn bảo mật quốc tế cho {$term}.",
                'url' => "https://owasp.org/search/?searchString={$encoded}",
            ];
        }
        if (preg_match('/(http|html|css|js|javascript|dom|api|rest|fetch|cors|async|promise)/i', $combined)) {
            $sources[] = [
                'domain' => 'MDN Web Docs',
                'badge' => 'Tài liệu chuẩn Web',
                'title' => "{$term} — MDN Web Docs Reference",
                'excerpt' => "Đặc tả kỹ thuật chuẩn Web và ví dụ mã nguồn cho {$term}.",
                'url' => "https://developer.mozilla.org/en-US/search?q={$encoded}",
            ];
        }

        $sources[] = [
            'domain' => 'Wikipedia',
            'badge' => 'Bách khoa học thuật',
            'title' => "{$term} — Wikipedia",
            'excerpt' => "Tổng quan định nghĩa, nguồn gốc và kiến thức nền tảng liên quan tới {$term}.",
            'url' => "https://en.wikipedia.org/wiki/Special:Search?search={$encoded}",
        ];

        if (count($sources) < 2) {
            $sources[] = [
                'domain' => 'Microsoft Learn',
                'badge' => 'Tài liệu kỹ thuật',
                'title' => "Tham chiếu kỹ thuật: {$term}",
                'excerpt' => "Tài liệu hướng dẫn chuyên sâu và ví dụ ứng dụng cho {$term}.",
                'url' => "https://learn.microsoft.com/en-us/search/?terms={$encoded}",
            ];
        }

        return array_slice($sources, 0, 4);
    }

    public function lookupLivingTerm(Request $request)
    {
        $validated = $request->validate([
            'course_id' => 'nullable|integer',
            'lecture_id' => 'nullable|integer',
            'slide_number' => 'nullable|integer',
            'selected_text' => 'required|string|max:240',
            'surrounding_sentence' => 'nullable|string|max:2000',
            'origin_label' => 'nullable|string|max:120',
        ]);

        $term = trim((string) $validated['selected_text']);
        $courseId = !empty($validated['course_id']) ? (int) $validated['course_id'] : null;
        $lectureId = !empty($validated['lecture_id']) ? (int) $validated['lecture_id'] : null;
        $slideNum = !empty($validated['slide_number']) ? (int) $validated['slide_number'] : null;
        $surrounding = trim((string) ($validated['surrounding_sentence'] ?? '')) ?: $term;

        $course = $courseId ? DB::table('courses')->where('id', $courseId)->first() : null;
        $courseTitle = $course ? (string) $course->name : 'Khoa học Máy tính';

        $originLabel = trim((string) ($validated['origin_label'] ?? ''));
        if ($originLabel === '') {
            if ($lectureId && $slideNum) {
                $originLabel = "Bài {$lectureId} • Slide {$slideNum}";
            } elseif ($slideNum) {
                $originLabel = "Slide {$slideNum}";
            } elseif ($lectureId) {
                $originLabel = "Bài {$lectureId}";
            } else {
                $originLabel = 'Từ điển sống';
            }
        }

        $aiPayload = null;
        $aiUrl = rtrim((string) env('AI_SERVICE_URL', 'http://127.0.0.1:8001'), '/');
        try {
            $resp = Http::timeout(22)->post("{$aiUrl}/ai/living-dictionary/lookup", [
                'selected_text' => $term,
                'surrounding_sentence' => $surrounding,
                'course_title' => $courseTitle,
                'origin_label' => $originLabel,
            ]);
            if ($resp->successful()) {
                $aiPayload = $resp->json();
            }
        } catch (\Throwable $e) {
            Log::warning("lookupLivingTerm AI fallback for '{$term}': " . $e->getMessage());
        }

        $aiExplanation = trim((string) ($aiPayload['ai_explanation'] ?? ''));
        $codeExample = $aiPayload['code_example'] ?? null;
        $simpleFollowup = trim((string) ($aiPayload['simple_followup'] ?? ''));
        $pitfallFollowup = trim((string) ($aiPayload['pitfall_followup'] ?? ''));
        $trustedSources = is_array($aiPayload['trusted_sources'] ?? null) ? $aiPayload['trusted_sources'] : [];


        if ($aiExplanation === '') {
            $isSql = (bool) preg_match('/(sql|trancount|declare|select|begin|rollback|table|varchar|date)/i', "{$term} {$surrounding} {$courseTitle}");
            $aiExplanation = "\"{$term}\" là thuật ngữ chuyên môn trong học phần {$courseTitle}, xuất hiện ở ngữ cảnh: \"{$surrounding}\". Thành phần này quyết định hành vi xử lý dữ liệu và logic thực thi chuẩn xác trong bài giảng.";
            if ($isSql && empty($codeExample)) {
                $codeExample = "-- Minh họa áp dụng {$term}\nBEGIN TRY\n    PRINT N'Kiểm tra {$term}';\nEND TRY\nBEGIN CATCH\n    IF @@TRANCOUNT > 0 ROLLBACK TRAN;\nEND CATCH;";
            }
        }
        if ($simpleFollowup === '') {
            $simpleFollowup = "Hình dung \"{$term}\" giống như chốt kiểm soát quy trình: giúp đảm bảo các bước xử lý trước khi ghi nhận kết quả luôn nhất quán và an toàn.";
        }
        if ($pitfallFollowup === '') {
            $pitfallFollowup = "Sinh viên dễ nhầm phạm vi áp dụng hoặc bỏ qua điều kiện biên khi viết/đọc \"{$term}\" trong đề thi trắc nghiệm lẫn tự luận.";
        }
        if (empty($trustedSources)) {
            $trustedSources = $this->buildTrustedSourcesFallback($term, $surrounding, $courseTitle);
        }

        return response()->json([
            'term' => $term,
            'origin_label' => $originLabel,
            'lecture_id' => $lectureId,
            'slide_number' => $slideNum,
            'context_quote' => $surrounding,
            'ai_explanation' => $aiExplanation,
            'code_example' => $codeExample,
            'simple_followup' => $simpleFollowup,
            'pitfall_followup' => $pitfallFollowup,
            'trusted_sources' => $trustedSources,
        ]);
    }

    public function getSavedLivingEntries(int $courseId)
    {
        if (!Schema::hasTable('living_dictionary_entries')) {
            return response()->json([
                'course_id' => $courseId,
                'entries' => [],
            ]);
        }

        $rows = DB::table('living_dictionary_entries')
            ->where(function ($q) use ($courseId) {
                $q->where('course_id', $courseId)->orWhereNull('course_id');
            })
            ->orderByDesc('is_new')
            ->orderByDesc('id')
            ->get();

        $entries = $rows->map(function ($r) {
            $sources = json_decode((string) ($r->trusted_sources_json ?? '[]'), true);
            return [
                'id' => (int) $r->id,
                'term' => (string) $r->term,
                'origin_label' => (string) ($r->origin_label ?: 'Từ điển sống'),
                'lecture_id' => $r->lecture_id !== null ? (int) $r->lecture_id : null,
                'slide_number' => $r->slide_number !== null ? (int) $r->slide_number : null,
                'context_quote' => (string) ($r->context_quote ?? ''),
                'ai_explanation' => (string) $r->ai_explanation,
                'code_example' => $r->code_example !== null ? (string) $r->code_example : null,
                'simple_followup' => $r->simple_followup !== null ? (string) $r->simple_followup : null,
                'pitfall_followup' => $r->pitfall_followup !== null ? (string) $r->pitfall_followup : null,
                'trusted_sources' => is_array($sources) ? $sources : [],
                'is_mastered' => (bool) $r->is_mastered,
                'is_new' => (bool) $r->is_new,
            ];
        })->values();

        return response()->json([
            'course_id' => $courseId,
            'entries' => $entries,
        ]);
    }

    public function saveLivingDictionaryEntry(Request $request)
    {
        if (!Schema::hasTable('living_dictionary_entries')) {
            return response()->json(['error' => 'Living dictionary table missing'], 500);
        }

        $validated = $request->validate([
            'course_id' => 'nullable|integer',
            'lecture_id' => 'nullable|integer',
            'slide_number' => 'nullable|integer',
            'origin_label' => 'nullable|string|max:120',
            'term' => 'required|string|max:220',
            'context_quote' => 'nullable|string|max:2000',
            'ai_explanation' => 'required|string',
            'code_example' => 'nullable|string',
            'simple_followup' => 'nullable|string',
            'pitfall_followup' => 'nullable|string',
            'trusted_sources' => 'nullable|array',
        ]);

        $courseId = !empty($validated['course_id']) ? (int) $validated['course_id'] : null;
        if ($courseId !== null && !DB::table('courses')->where('id', $courseId)->exists()) {
            $courseId = null;
        }

        $term = trim((string) $validated['term']);
        $originLabel = trim((string) ($validated['origin_label'] ?? 'Từ điển sống')) ?: 'Từ điển sống';

        $existing = DB::table('living_dictionary_entries')
            ->where(function ($q) use ($courseId) {
                if ($courseId === null) {
                    $q->whereNull('course_id');
                } else {
                    $q->where('course_id', $courseId);
                }
            })
            ->whereRaw('LOWER(term) = ?', [mb_strtolower($term)])
            ->first();

        $payload = [
            'course_id' => $courseId,
            'lecture_id' => !empty($validated['lecture_id']) ? (int) $validated['lecture_id'] : null,
            'slide_number' => !empty($validated['slide_number']) ? (int) $validated['slide_number'] : null,
            'origin_label' => $originLabel,
            'term' => $term,
            'context_quote' => (string) ($validated['context_quote'] ?? ''),
            'ai_explanation' => (string) $validated['ai_explanation'],
            'code_example' => $validated['code_example'] ?? null,
            'simple_followup' => $validated['simple_followup'] ?? null,
            'pitfall_followup' => $validated['pitfall_followup'] ?? null,
            'trusted_sources_json' => json_encode($validated['trusted_sources'] ?? [], JSON_UNESCAPED_UNICODE),
            'is_new' => true,
            'updated_at' => now(),
        ];

        if ($existing) {
            DB::table('living_dictionary_entries')->where('id', $existing->id)->update($payload);
            $entryId = (int) $existing->id;
            $isMastered = (bool) $existing->is_mastered;
        } else {
            $payload['is_mastered'] = false;
            $payload['created_at'] = now();
            $entryId = (int) DB::table('living_dictionary_entries')->insertGetId($payload);
            $isMastered = false;
        }

        return response()->json([
            'id' => $entryId,
            'term' => $term,
            'origin_label' => $originLabel,
            'lecture_id' => $payload['lecture_id'],
            'slide_number' => $payload['slide_number'],
            'context_quote' => $payload['context_quote'],
            'ai_explanation' => $payload['ai_explanation'],
            'code_example' => $payload['code_example'],
            'simple_followup' => $payload['simple_followup'],
            'pitfall_followup' => $payload['pitfall_followup'],
            'trusted_sources' => $validated['trusted_sources'] ?? [],
            'is_mastered' => $isMastered,
            'is_new' => true,
        ], 201);
    }

    public function toggleLivingEntryMastery(int $entryId)
    {
        if (!Schema::hasTable('living_dictionary_entries')) {
            return response()->json(['error' => 'Living dictionary table missing'], 404);
        }
        $row = DB::table('living_dictionary_entries')->where('id', $entryId)->first();
        if (!$row) {
            return response()->json(['error' => 'Entry not found'], 404);
        }

        $nextMastered = !((bool) $row->is_mastered);
        DB::table('living_dictionary_entries')
            ->where('id', $entryId)
            ->update([
                'is_mastered' => $nextMastered,
                'is_new' => false,
                'updated_at' => now(),
            ]);

        return response()->json([
            'id' => $entryId,
            'is_mastered' => $nextMastered,
            'is_new' => false,
        ]);
    }

    public function deleteLivingEntry(int $entryId)
    {
        if (!Schema::hasTable('living_dictionary_entries')) {
            return response()->json(['error' => 'Living dictionary table missing'], 404);
        }
        $deleted = DB::table('living_dictionary_entries')->where('id', $entryId)->delete();
        if (!$deleted) {
            return response()->json(['error' => 'Entry not found'], 404);
        }

        return response()->json([
            'deleted' => true,
            'id' => $entryId,
        ]);
    }

    /**
     * =========================================================================
     * 8. FEYNMAN VOICE CHECK (TỰ GIẢNG LẠI & VẤN ĐÁP BẰNG GIỌNG NÓI)
     * =========================================================================
     */
    public function evaluateFeynmanVoice(Request $request)
    {
        @set_time_limit(600);
        @ini_set('max_execution_time', '600');
        @ini_set('memory_limit', '1024M');

        $validated = $request->validate([
            'audio_file' => 'required|file|max:524288',
            'course_id' => 'nullable|integer',
            'vault_slide_id' => 'nullable|integer',
            'lecture_id' => 'nullable|integer',
            'slide_file' => 'nullable|file|max:102400',
            'language' => 'nullable|string|max:12',
        ]);

        $courseId = !empty($validated['course_id']) ? (int) $validated['course_id'] : null;
        $vaultSlideId = !empty($validated['vault_slide_id']) ? (int) $validated['vault_slide_id'] : null;
        $lectureId = !empty($validated['lecture_id']) ? (int) $validated['lecture_id'] : null;
        $language = $validated['language'] ?? 'auto';

        $courseTitle = 'Đại học';
        if ($courseId) {
            $c = DB::table('courses')->where('id', $courseId)->first();
            if ($c && !empty($c->name)) {
                $courseTitle = (string) $c->name;
            }
        }

        $aiUrl = rtrim((string) env('AI_SERVICE_URL', 'http://127.0.0.1:8001'), '/');
        if (!str_contains($aiUrl, '/api/v1')) {
            $aiBaseRoot = $aiUrl;
            $aiApiPrefix = "{$aiUrl}/api/v1";
        } else {
            $aiApiPrefix = $aiUrl;
            $aiBaseRoot = preg_replace('#/api/v1$#', '', $aiUrl);
        }

        $documentText = '';
        $documentTitle = 'Tài liệu học tập';

        // Ưu tiên 1: File tài liệu mới tải kèm (PDF / DOCX / PPTX / TXT) -> parse ngay và tự lưu vào Slide Vault
        if ($request->hasFile('slide_file')) {
            $slideFile = $request->file('slide_file');
            $origName = $slideFile->getClientOriginalName() ?: 'document.docx';
            $documentTitle = preg_replace('/\.(pdf|pptx?|docx?|txt|md)$/iu', '', $origName) ?: $origName;
            $parsedBlocks = [];
            $pageCount = 1;
            try {
                $parseResp = Http::timeout(180)
                    ->attach('slide_file', fopen($slideFile->getRealPath(), 'r'), $origName)
                    ->post("{$aiBaseRoot}/ai/parse-slide-blocks");
                if ($parseResp->successful()) {
                    $pData = $parseResp->json();
                    $parsedBlocks = $pData['blocks'] ?? [];
                    $pageCount = (int) ($pData['page_count'] ?? 1);
                    $lines = [];
                    foreach ($parsedBlocks as $blk) {
                        $p = (int) ($blk['slide_page'] ?? 1);
                        $txt = trim((string) ($blk['text'] ?? ''));
                        if ($txt !== '') {
                            $lines[] = "[Trang {$p}] {$txt}";
                        }
                    }
                    $documentText = implode("\n", $lines);
                }
            } catch (\Throwable $e) {
                Log::warning('evaluateFeynmanVoice parse slide_file failed: ' . $e->getMessage());
            }

            if ($courseId && !empty($parsedBlocks) && DB::table('courses')->where('id', $courseId)->exists()) {
                try {
                    $storedPath = $slideFile->store('slides', 'public');
                    DB::table('course_slide_vaults')->insertGetId([
                        'course_id' => $courseId,
                        'file_name' => $origName,
                        'file_path' => $storedPath,
                        'mime_type' => $slideFile->getClientMimeType() ?: 'application/octet-stream',
                        'page_count' => $pageCount,
                        'parsed_blocks_json' => json_encode($parsedBlocks, JSON_UNESCAPED_UNICODE),
                        'created_at' => now(),
                        'updated_at' => now(),
                    ]);
                } catch (\Throwable $e) {
                    Log::warning('Auto-save Feynman slide to vault skipped: ' . $e->getMessage());
                }
            }
        } elseif ($vaultSlideId) {
            // Ưu tiên 2: Tài liệu đã nạp sẵn trong Kho môn học
            $vault = DB::table('course_slide_vaults')->where('id', $vaultSlideId)->first();
            if (!$vault) {
                return response()->json(['error' => 'Không tìm thấy tài liệu trong kho môn học.'], 404);
            }
            $documentTitle = preg_replace('/\.(pdf|pptx?|docx?|txt|md)$/iu', '', (string) $vault->file_name) ?: (string) $vault->file_name;
            $blocks = json_decode((string) ($vault->parsed_blocks_json ?? '[]'), true) ?: [];
            $lines = [];
            foreach ($blocks as $blk) {
                $p = (int) ($blk['slide_page'] ?? 1);
                $txt = trim((string) ($blk['text'] ?? ''));
                if ($txt !== '') {
                    $lines[] = "[Trang {$p}] {$txt}";
                }
            }
            $documentText = implode("\n", $lines);
        } elseif ($lectureId) {
            // Ưu tiên 3: Nội dung từ bài giảng hiện có
            $lec = DB::table('lectures')->where('id', $lectureId)->first();
            if ($lec) {
                $documentTitle = (string) $lec->title;
                if (!$courseId && $lec->course_id) {
                    $c = DB::table('courses')->where('id', $lec->course_id)->first();
                    if ($c && !empty($c->name)) {
                        $courseTitle = (string) $c->name;
                    }
                }
                $blockRows = DB::table('lecture_slide_blocks')
                    ->where('lecture_id', $lectureId)
                    ->orderBy('slide_page')
                    ->orderBy('block_index')
                    ->get();
                if ($blockRows->isNotEmpty()) {
                    $documentText = $blockRows->map(fn ($b) => "[Trang {$b->slide_page}] {$b->original_slide_text}")->implode("\n");

                }
            }
        }

        if (trim($documentText) === '') {
            return response()->json([
                'error' => 'Chưa có nội dung tài liệu để đối chiếu. Vui lòng chọn tài liệu trong kho hoặc tải file Word/PDF.',
            ], 422);
        }

        $audioFile = $request->file('audio_file');
        $origAudioName = $audioFile->getClientOriginalName() ?: 'feynman_voice.m4a';
        if (!str_contains($origAudioName, '.')) {
            $origAudioName .= '.m4a';
        }

        try {
            $resp = Http::timeout(480)
                ->attach('audio_file', fopen($audioFile->getRealPath(), 'r'), $origAudioName)
                ->post("{$aiApiPrefix}/pipeline/feynman-voice-check", [
                    'document_text' => $documentText,
                    'document_title' => $documentTitle,
                    'course_title' => $courseTitle,
                    'language' => $language,
                ]);

            if (!$resp->successful()) {
                return response()->json([
                    'error' => 'AI Service không thể chấm bài Feynman lúc này.',
                    'detail' => $resp->body(),
                ], $resp->status());
            }

            $data = $resp->json();
            $data['document_title'] = $documentTitle;
            return response()->json($data);
        } catch (\Throwable $e) {
            Log::error('evaluateFeynmanVoice error: ' . $e->getMessage());
            return response()->json([
                'error' => 'Lỗi kết nối AI Service khi chấm bài tự giảng lại.',
                'message' => $e->getMessage(),
            ], 500);
        }
    }

    /**
     * =========================================================================
     * 9. KHO ĐỀ TRẮC NGHIỆM ÔN TẬP THEO MÔN HỌC (COURSE QUIZ BANK)
     * =========================================================================
     */
    private function formatQuizRecord(object $quiz, ?string $lectureTitle = null, bool $includeQuestions = true): array
    {
        $questions = [];
        if ($includeQuestions && Schema::hasTable('course_quiz_questions')) {
            $qRows = DB::table('course_quiz_questions')
                ->where('quiz_id', $quiz->id)
                ->orderBy('order_index')
                ->orderBy('id')
                ->get();
            foreach ($qRows as $qr) {
                $opts = json_decode((string) ($qr->options_json ?? '[]'), true);
                if (!is_array($opts)) {
                    $opts = [];
                }
                $questions[] = [
                    'id' => (int) $qr->id,
                    'order_index' => (int) $qr->order_index,
                    'question_text' => (string) $qr->question_text,
                    'options' => array_values(array_map('strval', $opts)),
                    'correct_index' => (int) $qr->correct_index,
                    'explanation' => (string) ($qr->explanation ?? ''),
                    'slide_number' => $qr->slide_number !== null ? (int) $qr->slide_number : null,
                    'difficulty_tag' => (string) ($qr->difficulty_tag ?: 'core'),
                    'last_selected_index' => $qr->last_selected_index !== null ? (int) $qr->last_selected_index : null,
                    'is_last_correct' => $qr->is_last_correct !== null ? (bool) $qr->is_last_correct : null,
                ];
            }
        }

        return [
            'id' => (int) $quiz->id,
            'course_id' => (int) $quiz->course_id,
            'lecture_id' => $quiz->lecture_id !== null ? (int) $quiz->lecture_id : null,
            'lecture_title' => $lectureTitle,
            'title' => (string) $quiz->title,
            'source_label' => (string) ($quiz->source_label ?? ''),
            'question_count' => (int) $quiz->question_count,
            'attempt_count' => (int) $quiz->attempt_count,
            'last_score_percent' => $quiz->last_score_percent !== null ? (int) $quiz->last_score_percent : null,
            'best_score_percent' => $quiz->best_score_percent !== null ? (int) $quiz->best_score_percent : null,
            'last_correct_count' => $quiz->last_correct_count !== null ? (int) $quiz->last_correct_count : null,
            'last_attempted_at' => $quiz->last_attempted_at ? (string) $quiz->last_attempted_at : null,
            'created_at' => $quiz->created_at ? (string) $quiz->created_at : null,
            'questions' => $questions,
        ];
    }

    private function buildFallbackQuizQuestions(string $lectureTitle, array $slidesPayload, int $targetCount): array
    {
        $pool = array_values(array_filter($slidesPayload, fn ($s) => trim((string) ($s['text'] ?? '')) !== '' || !empty($s['notes'])));
        if (empty($pool)) {
            $pool = [[
                'slide_number' => 1,
                'title' => $lectureTitle,
                'text' => "Nội dung trọng tâm của bài giảng {$lectureTitle}.",
                'notes' => [],
                'is_confused' => false,
            ]];
        }

        $generated = [];
        $count = min($targetCount, max(3, count($pool)));
        for ($i = 0; $i < $count; $i++) {
            $sl = $pool[$i % count($pool)];
            $pNum = max(1, (int) ($sl['slide_number'] ?? 1));
            $sTitle = trim((string) ($sl['title'] ?? "Trang {$pNum}"));
            $noteFirst = !empty($sl['notes']) ? trim((string) $sl['notes'][0]) : '';
            $textFirst = trim(explode("\n", (string) ($sl['text'] ?? ''))[0] ?? '');
            $fact = mb_substr($noteFirst !== '' ? $noteFirst : ($textFirst !== '' ? $textFirst : $sTitle), 0, 140);

            $opts = [
                $fact,
                "Không có mối liên hệ nào với nội dung Trang {$pNum}",
                "Chỉ đúng khi loại bỏ các điều kiện nêu trong {$sTitle}",
                "Là phát biểu trái ngược với định nghĩa trong bài {$lectureTitle}",
            ];
            $shift = $i % 4;
            $rotated = [];
            for ($k = 0; $k < 4; $k++) {
                $rotated[($k + $shift) % 4] = $opts[$k];
            }
            ksort($rotated);

            $generated[] = [
                'question_text' => "Phát biểu nào sau đây đúng nhất với kiến thức trọng tâm ở Trang {$pNum} ({$sTitle})?",
                'options' => array_values($rotated),
                'correct_index' => $shift,
                'explanation' => "Căn cứ nội dung Trang {$pNum}: {$fact}",
                'slide_number' => $pNum,
                'difficulty_tag' => !empty($sl['is_confused']) ? 'exam_trap' : 'core',
            ];
        }
        return $generated;
    }

    public function generateLectureQuiz(Request $request, int $lectureId)
    {
        @set_time_limit(300);

        if (!Schema::hasTable('course_quizzes') || !Schema::hasTable('course_quiz_questions')) {
            return response()->json(['error' => 'Bảng course_quizzes chưa được tạo. Hãy chạy php artisan migrate.'], 500);
        }

        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['error' => 'Không tìm thấy bài giảng.'], 404);
        }

        $validated = $request->validate([
            'question_count' => 'nullable|integer|min:3|max:15',
        ]);
        $questionCount = (int) ($validated['question_count'] ?? 6);
        $courseId = (int) $lecture->course_id;
        $course = DB::table('courses')->where('id', $courseId)->first();
        $courseTitle = $course ? (string) $course->name : 'Môn học';

        $blocksByPage = DB::table('lecture_slide_blocks')
            ->where('lecture_id', $lectureId)
            ->orderBy('slide_page')
            ->orderBy('block_index')
            ->get()
            ->groupBy('slide_page');

        $notesByBlock = DB::table('inline_block_notes')
            ->where('lecture_id', $lectureId)
            ->get()
            ->groupBy('block_id');

        $slidesPayload = [];
        if ($blocksByPage->isNotEmpty()) {
            foreach ($blocksByPage as $pageNum => $bList) {
                $first = $bList->first();
                $pTitle = $first ? trim((string) $first->original_slide_text) : "Trang {$pageNum}";
                $pText = $bList->pluck('original_slide_text')->implode("\n");
                $isConfused = $bList->contains(fn ($b) => (bool) $b->is_confused);
                $pageNotes = [];
                foreach ($bList as $blk) {
                    foreach (($notesByBlock->get($blk->block_id) ?? collect()) as $n) {
                        $pageNotes[] = trim((string) $n->explanation_text);
                    }
                }
                $slidesPayload[] = [
                    'slide_number' => (int) $pageNum,
                    'title' => mb_substr($pTitle, 0, 140),
                    'text' => mb_substr($pText, 0, 900),
                    'notes' => array_slice(array_values(array_filter($pageNotes)), 0, 5),
                    'is_confused' => $isConfused,
                ];
            }

        }


        $savedTerms = [];
        if (Schema::hasTable('living_dictionary_entries')) {
            $savedTerms = DB::table('living_dictionary_entries')
                ->where('course_id', $courseId)
                ->orderBy('is_mastered')
                ->orderByDesc('id')
                ->limit(25)
                ->pluck('term')
                ->map(fn ($t) => trim((string) $t))
                ->filter()
                ->values()
                ->all();
        }

        $aiUrl = rtrim((string) env('AI_SERVICE_URL', 'http://127.0.0.1:8001'), '/');
        if (!str_contains($aiUrl, '/api/v1')) {
            $aiUrl .= '/api/v1';
        }

        $quizTitle = "Ôn tập: {$lecture->title}";
        $questions = [];
        try {
            $resp = Http::timeout(90)->post("{$aiUrl}/pipeline/quizzes/generate", [
                'course_title' => $courseTitle,
                'lecture_title' => (string) $lecture->title,
                'question_count' => $questionCount,
                'slides' => $slidesPayload,
                'saved_terms' => $savedTerms,
            ]);
            if ($resp->successful()) {
                $body = $resp->json();
                if (!empty($body['quiz_title'])) {
                    $quizTitle = (string) $body['quiz_title'];
                }
                if (!empty($body['questions']) && is_array($body['questions'])) {
                    $questions = $body['questions'];
                }
            }
        } catch (\Throwable $e) {
            Log::warning("generateLectureQuiz AI fallback for lecture #{$lectureId}: " . $e->getMessage());
        }

        if (empty($questions)) {
            $questions = $this->buildFallbackQuizQuestions((string) $lecture->title, $slidesPayload, $questionCount);
        }

        $quizId = DB::transaction(function () use ($courseId, $lectureId, $lecture, $quizTitle, $questions) {
            $cleanTitle = mb_substr(trim($quizTitle) ?: "Ôn tập: {$lecture->title}", 0, 240);
            $sourceLabel = mb_substr("Bài #{$lectureId} • {$lecture->title}", 0, 155);
            $newQuizId = DB::table('course_quizzes')->insertGetId([
                'course_id' => $courseId,
                'lecture_id' => $lectureId,
                'title' => $cleanTitle,
                'source_label' => $sourceLabel,
                'question_count' => count($questions),
                'attempt_count' => 0,
                'created_at' => now(),
                'updated_at' => now(),
            ]);

            foreach (array_values($questions) as $idx => $q) {
                $opts = array_values(array_slice(array_map('strval', $q['options'] ?? []), 0, 4));
                while (count($opts) < 4) {
                    $opts[] = 'Phương án khác chưa đúng theo bài học';
                }
                $correctIdx = max(0, min(3, (int) ($q['correct_index'] ?? 0)));
                $slideNum = isset($q['slide_number']) && (int) $q['slide_number'] > 0 ? (int) $q['slide_number'] : 1;
                $diffTag = in_array($q['difficulty_tag'] ?? 'core', ['core', 'application', 'exam_trap'], true)
                    ? (string) $q['difficulty_tag']
                    : 'core';

                DB::table('course_quiz_questions')->insert([
                    'quiz_id' => $newQuizId,
                    'order_index' => $idx + 1,
                    'question_text' => (string) ($q['question_text'] ?? 'Câu hỏi ôn tập'),
                    'options_json' => json_encode($opts, JSON_UNESCAPED_UNICODE),
                    'correct_index' => $correctIdx,
                    'explanation' => (string) ($q['explanation'] ?? ''),
                    'slide_number' => $slideNum,
                    'difficulty_tag' => $diffTag,
                    'created_at' => now(),
                    'updated_at' => now(),
                ]);
            }

            return (int) $newQuizId;
        });

        $createdQuiz = DB::table('course_quizzes')->where('id', $quizId)->first();
        return response()->json(
            $this->formatQuizRecord($createdQuiz, (string) $lecture->title, true),
            201
        );
    }

    public function getCourseQuizzes(int $courseId)
    {
        if (!Schema::hasTable('course_quizzes')) {
            return response()->json([
                'course_id' => $courseId,
                'quizzes' => [],
            ]);
        }

        $quizRows = DB::table('course_quizzes')
            ->where('course_id', $courseId)
            ->orderByDesc('id')
            ->get();

        $lectureIds = $quizRows->pluck('lecture_id')->filter()->unique()->values()->all();
        $lectureTitleMap = !empty($lectureIds)
            ? DB::table('lectures')->whereIn('id', $lectureIds)->pluck('title', 'id')
            : collect();

        $quizzes = $quizRows->map(function ($qr) use ($lectureTitleMap) {
            $lecTitle = $qr->lecture_id ? ($lectureTitleMap[$qr->lecture_id] ?? null) : null;
            return $this->formatQuizRecord($qr, $lecTitle ? (string) $lecTitle : null, true);
        })->values();

        return response()->json([
            'course_id' => $courseId,
            'quizzes' => $quizzes,
        ]);
    }

    public function getQuizDetail(int $quizId)
    {
        if (!Schema::hasTable('course_quizzes')) {
            return response()->json(['error' => 'Quiz table missing'], 404);
        }
        $quiz = DB::table('course_quizzes')->where('id', $quizId)->first();
        if (!$quiz) {
            return response()->json(['error' => 'Không tìm thấy bộ đề trắc nghiệm.'], 404);
        }
        $lecTitle = $quiz->lecture_id
            ? DB::table('lectures')->where('id', $quiz->lecture_id)->value('title')
            : null;

        return response()->json(
            $this->formatQuizRecord($quiz, $lecTitle ? (string) $lecTitle : null, true)
        );
    }

    public function submitQuizAttempt(Request $request, int $quizId)
    {
        if (!Schema::hasTable('course_quizzes') || !Schema::hasTable('course_quiz_questions')) {
            return response()->json(['error' => 'Quiz table missing'], 404);
        }
        $quiz = DB::table('course_quizzes')->where('id', $quizId)->first();
        if (!$quiz) {
            return response()->json(['error' => 'Không tìm thấy bộ đề trắc nghiệm.'], 404);
        }

        $validated = $request->validate([
            'answers' => 'required|array',
            'answers.*.question_id' => 'required|integer',
            'answers.*.selected_index' => 'required|integer|min:-1|max:3',
        ]);

        $answerMap = [];
        foreach ($validated['answers'] as $ans) {
            $answerMap[(int) $ans['question_id']] = (int) $ans['selected_index'];
        }

        $qRows = DB::table('course_quiz_questions')
            ->where('quiz_id', $quizId)
            ->orderBy('order_index')
            ->get();

        $total = $qRows->count();
        $correctCount = 0;
        $slideTotal = [];
        $slideCorrect = [];

        DB::transaction(function () use ($qRows, $answerMap, $quizId, $quiz, $total, &$correctCount, &$slideTotal, &$slideCorrect) {
            foreach ($qRows as $qr) {
                $qId = (int) $qr->id;
                $selected = array_key_exists($qId, $answerMap) ? $answerMap[$qId] : -1;
                $isCorrect = ($selected >= 0 && $selected === (int) $qr->correct_index);
                if ($isCorrect) {
                    $correctCount++;
                }
                if ($qr->slide_number !== null && (int) $qr->slide_number > 0) {
                    $sNum = (int) $qr->slide_number;
                    $slideTotal[$sNum] = ($slideTotal[$sNum] ?? 0) + 1;
                    if ($isCorrect) {
                        $slideCorrect[$sNum] = ($slideCorrect[$sNum] ?? 0) + 1;
                    }
                }
                DB::table('course_quiz_questions')
                    ->where('id', $qId)
                    ->update([
                        'last_selected_index' => $selected >= 0 ? $selected : null,
                        'is_last_correct' => $isCorrect,
                        'updated_at' => now(),
                    ]);
            }

            $scorePercent = $total > 0 ? (int) round(($correctCount / $total) * 100) : 0;
            $prevBest = $quiz->best_score_percent !== null ? (int) $quiz->best_score_percent : 0;

            DB::table('course_quizzes')->where('id', $quizId)->update([
                'attempt_count' => (int) $quiz->attempt_count + 1,
                'last_score_percent' => $scorePercent,
                'best_score_percent' => max($prevBest, $scorePercent),
                'last_correct_count' => $correctCount,
                'last_attempted_at' => now(),
                'updated_at' => now(),
            ]);
        });

        $scorePercent = $total > 0 ? (int) round(($correctCount / $total) * 100) : 0;
        $mindmapUpdated = false;

        if ($quiz->lecture_id && Schema::hasTable('course_mindmap_leaves')) {
            if ($scorePercent >= 80) {
                $affected = DB::table('course_mindmap_leaves')
                    ->where('course_id', $quiz->course_id)
                    ->where('lecture_id', $quiz->lecture_id)
                    ->where('is_mastered', false)
                    ->update(['is_mastered' => true, 'updated_at' => now()]);
                $mindmapUpdated = $affected > 0;
            } else {
                $masteredSlides = [];
                foreach ($slideTotal as $sNum => $tCount) {
                    if ($tCount > 0 && ($slideCorrect[$sNum] ?? 0) === $tCount) {
                        $masteredSlides[] = $sNum;
                    }
                }
                if (!empty($masteredSlides)) {
                    $affected = DB::table('course_mindmap_leaves')
                        ->where('course_id', $quiz->course_id)
                        ->where('lecture_id', $quiz->lecture_id)
                        ->whereIn('slide_number', $masteredSlides)
                        ->where('is_mastered', false)
                        ->update(['is_mastered' => true, 'updated_at' => now()]);
                    $mindmapUpdated = $affected > 0;
                }
            }
        }

        $updatedQuiz = DB::table('course_quizzes')->where('id', $quizId)->first();
        $lecTitle = $updatedQuiz->lecture_id
            ? DB::table('lectures')->where('id', $updatedQuiz->lecture_id)->value('title')
            : null;

        return response()->json([
            'quiz' => $this->formatQuizRecord($updatedQuiz, $lecTitle ? (string) $lecTitle : null, true),
            'correct_count' => $correctCount,
            'total_count' => $total,
            'score_percent' => $scorePercent,
            'mindmap_updated' => $mindmapUpdated,
        ]);
    }

    public function deleteCourseQuiz(int $quizId)
    {
        if (!Schema::hasTable('course_quizzes')) {
            return response()->json(['error' => 'Quiz table missing'], 404);
        }
        $deleted = DB::table('course_quizzes')->where('id', $quizId)->delete();
        if (!$deleted) {
            return response()->json(['error' => 'Không tìm thấy bộ đề để xóa.'], 404);
        }
        return response()->json([
            'deleted' => true,
            'id' => $quizId,
        ]);
    }
}
