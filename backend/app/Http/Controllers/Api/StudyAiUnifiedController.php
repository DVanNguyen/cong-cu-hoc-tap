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
            $pageTitle = ($firstBlock && $firstBlock->kind === 'heading' && trim((string) $firstBlock->original_slide_text) !== '')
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
                    'imageUrl' => $b->image_url ?? null,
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
        @set_time_limit(0);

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
                if (!empty($b->image_url)) {
                    $imgAbs = url($b->image_url);
                    $lines[] = "![Hình minh họa Trang {$pageNum}]({$imgAbs})";
                    if ($text !== '') {
                        $lines[] = "*{$text}*{$confusedTag}";
                    } elseif ($confusedTag !== '') {
                        $lines[] = trim($confusedTag);
                    }
                    $lines[] = "";
                } elseif ($b->kind === 'table' || (str_contains($text, "\n") && str_starts_with($text, '|'))) {
                    $lines[] = "";
                    $lines[] = $text;
                    if ($confusedTag !== '') {
                        $lines[] = trim($confusedTag);
                    }
                    $lines[] = "";
                } elseif ($b->kind === 'heading') {
                    if ($text !== '') {
                        $lines[] = "### {$text}{$confusedTag}";
                    }
                } elseif ($b->kind === 'formula') {
                    if ($text !== '') {
                        $lines[] = "- `{$text}`{$confusedTag}";
                    }
                } elseif ($text !== '') {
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
            $bText = trim((string) $b->original_slide_text);
            if ($bText === '' || $b->kind === 'table' || $b->kind === 'image') {
                continue;
            }
            $blocks[] = [
                'slide_page' => (int) $b->slide_page,
                'kind' => (string) $b->kind,
                'text' => $bText,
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
    private function inferSlideNumberFromDocumentText(string $needle, string $docText): int
    {
        $needleClean = mb_strtolower(trim($needle));
        if ($needleClean === '' || trim($docText) === '') {
            return 1;
        }
        $words = preg_split('/[^\p{L}\p{N}_]+/u', $needleClean, -1, PREG_SPLIT_NO_EMPTY) ?: [];
        $keywords = array_values(array_unique(array_filter($words, fn ($w) => mb_strlen($w) >= 3)));
        if (empty($keywords)) {
            return 1;
        }

        $pageScores = [];
        foreach (preg_split('/\r\n|\n|\r/', $docText) ?: [] as $line) {
            if (!preg_match('/^\[Trang\s+(\d+)\]\s*(.+)$/iu', trim($line), $m)) {
                continue;
            }
            $pNum = max(1, (int) $m[1]);
            $hay = mb_strtolower($m[2]);
            $hit = 0;
            foreach ($keywords as $kw) {
                if (str_contains($hay, $kw)) {
                    $hit++;
                }
            }
            if ($hit > 0) {
                $pageScores[$pNum] = ($pageScores[$pNum] ?? 0) + $hit;
            }
        }
        if (empty($pageScores)) {
            return 1;
        }
        arsort($pageScores);
        return (int) array_key_first($pageScores);
    }

    private function resolveLectureIdForFeynman(?int $courseId, ?int $lectureId, string $documentTitle): ?int
    {
        if ($lectureId && DB::table('lectures')->where('id', $lectureId)->exists()) {
            return $lectureId;
        }
        if (!$courseId) {
            return null;
        }
        $cleanTitle = mb_strtolower(trim($documentTitle));
        $lectures = DB::table('lectures')->where('course_id', $courseId)->orderByDesc('id')->get();
        if ($lectures->isEmpty()) {
            return null;
        }
        if ($cleanTitle !== '') {
            foreach ($lectures as $lec) {
                $lt = mb_strtolower(trim((string) $lec->title));
                if ($lt !== '' && ($lt === $cleanTitle || str_contains($lt, $cleanTitle) || str_contains($cleanTitle, $lt))) {
                    return (int) $lec->id;
                }
            }
        }
        return $lectures->count() === 1 ? (int) $lectures->first()->id : null;
    }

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
            'focus_start_page' => 'nullable|integer|min:1',
            'focus_end_page' => 'nullable|integer|min:1',
        ]);

        $courseId = !empty($validated['course_id']) ? (int) $validated['course_id'] : null;
        $vaultSlideId = !empty($validated['vault_slide_id']) ? (int) $validated['vault_slide_id'] : null;
        $lectureId = !empty($validated['lecture_id']) ? (int) $validated['lecture_id'] : null;
        $language = $validated['language'] ?? 'auto';
        $focusStartPage = !empty($validated['focus_start_page']) ? (int) $validated['focus_start_page'] : null;
        $focusEndPage = !empty($validated['focus_end_page']) ? (int) $validated['focus_end_page'] : null;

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
            $postFields = [
                'document_text' => $documentText,
                'document_title' => $documentTitle,
                'course_title' => $courseTitle,
                'language' => $language,
            ];
            if ($focusStartPage !== null) {
                $postFields['focus_start_page'] = (string) $focusStartPage;
            }
            if ($focusEndPage !== null) {
                $postFields['focus_end_page'] = (string) $focusEndPage;
            }

            $resp = Http::timeout(480)
                ->attach('audio_file', fopen($audioFile->getRealPath(), 'r'), $origAudioName)
                ->post("{$aiApiPrefix}/pipeline/feynman-voice-check", $postFields);

            if (!$resp->successful()) {
                return response()->json([
                    'error' => 'AI Service không thể chấm bài Feynman lúc này.',
                    'detail' => $resp->body(),
                ], $resp->status());
            }

            $data = $resp->json();
            $data['document_title'] = $documentTitle;

            $coveredExcerpt = trim((string) ($data['covered_document_excerpt'] ?? ''));
            unset($data['covered_document_excerpt']);

            $coveredSlides = array_values(array_map('intval', is_array($data['covered_slides'] ?? null) ? $data['covered_slides'] : []));
            $totalSlides = max(1, (int) ($data['total_slides'] ?? max(1, count($coveredSlides))));
            $coveragePercent = max(0, min(100, (int) ($data['coverage_percent'] ?? 100)));
            $scopeMode = (string) ($data['scope_mode'] ?? 'auto');
            $uncoveredHint = (string) ($data['uncovered_hint'] ?? '');

            $data['covered_slides'] = $coveredSlides;
            $data['total_slides'] = $totalSlides;
            $data['coverage_percent'] = $coveragePercent;
            $data['scope_mode'] = $scopeMode;
            $data['uncovered_hint'] = $uncoveredHint;

            $rawGaps = is_array($data['gaps_or_misconceptions'] ?? null) ? $data['gaps_or_misconceptions'] : [];
            $normalizedGaps = [];
            foreach ($rawGaps as $g) {
                $headline = trim((string) ($g['headline'] ?? ''));
                $correction = trim((string) ($g['correction'] ?? ''));
                $slideNo = !empty($g['slide_number']) && (int) $g['slide_number'] > 0
                    ? (int) $g['slide_number']
                    : $this->inferSlideNumberFromDocumentText("{$headline} {$correction}", $coveredExcerpt !== '' ? $coveredExcerpt : $documentText);
                $normalizedGaps[] = [
                    'issue_type' => (string) ($g['issue_type'] ?? 'missing'),
                    'headline' => $headline,
                    'correction' => $correction,
                    'slide_number' => $slideNo,
                    'resolved' => false,
                ];
            }
            $data['gaps_or_misconceptions'] = $normalizedGaps;

            $sessionId = null;
            if (Schema::hasTable('feynman_sessions')) {
                $linkedLectureId = $this->resolveLectureIdForFeynman($courseId, $lectureId, $documentTitle);
                $turnsPayload = [
                    'round1' => [
                        'student_transcript' => (string) ($data['student_transcript'] ?? ''),
                        'duration_sec' => (float) ($data['duration_sec'] ?? 0.0),
                        'verdict_title' => (string) ($data['verdict_title'] ?? ''),
                        'overall_feedback' => (string) ($data['overall_feedback'] ?? ''),
                        'correct_points' => is_array($data['correct_points'] ?? null) ? $data['correct_points'] : [],
                        'covered_slides' => $coveredSlides,
                        'total_slides' => $totalSlides,
                        'coverage_percent' => $coveragePercent,
                        'scope_mode' => $scopeMode,
                        'uncovered_hint' => $uncoveredHint,
                    ],
                    'followups' => [],
                ];
                try {
                    $sessionId = DB::table('feynman_sessions')->insertGetId([
                        'course_id' => $courseId,
                        'lecture_id' => $linkedLectureId,
                        'vault_slide_id' => $vaultSlideId,
                        'document_title' => mb_substr($documentTitle, 0, 250),
                        'document_excerpt' => mb_substr($coveredExcerpt !== '' ? $coveredExcerpt : $documentText, 0, 16000),
                        'mastery_score' => max(0, min(100, (int) ($data['mastery_score'] ?? 0))),
                        'turn_count' => 1,
                        'gaps_json' => json_encode($normalizedGaps, JSON_UNESCAPED_UNICODE),
                        'turns_json' => json_encode($turnsPayload, JSON_UNESCAPED_UNICODE),
                        'current_socratic_question' => (string) ($data['socratic_question'] ?? ''),
                        'current_socratic_hint' => (string) ($data['socratic_hint_answer'] ?? ''),
                        'created_at' => now(),
                        'updated_at' => now(),
                    ]);
                } catch (\Throwable $se) {
                    Log::warning('Failed to persist feynman_session: ' . $se->getMessage());
                }
            }

            $data['session_id'] = $sessionId;
            $data['turn_count'] = 1;
            $data['oral_turns'] = [];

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
     * POST /api/v1/feynman/sessions/{sessionId}/reply
     * Phòng thi vấn đáp mô phỏng nhiều vòng (Multi-Turn Socratic Oral Exam).
     */
    public function replyFeynmanOralQuestion(Request $request, int $sessionId)
    {
        @set_time_limit(600);
        @ini_set('max_execution_time', '600');
        @ini_set('memory_limit', '1024M');

        if (!Schema::hasTable('feynman_sessions')) {
            return response()->json(['error' => 'Bảng feynman_sessions chưa được tạo. Hãy chạy php artisan migrate.'], 500);
        }

        $validated = $request->validate([
            'audio_file' => 'required|file|max:524288',
            'language' => 'nullable|string|max:12',
        ]);

        $session = DB::table('feynman_sessions')->where('id', $sessionId)->first();
        if (!$session) {
            return response()->json(['error' => 'Không tìm thấy phiên vấn đáp Feynman.'], 404);
        }

        $currentQuestion = trim((string) ($session->current_socratic_question ?? ''));
        $docText = trim((string) ($session->document_excerpt ?? ''));
        if ($currentQuestion === '' || $docText === '') {
            return response()->json(['error' => 'Phiên vấn đáp thiếu câu hỏi hoặc nội dung tài liệu gốc.'], 422);
        }

        $courseTitle = 'Đại học';
        if ($session->course_id) {
            $c = DB::table('courses')->where('id', $session->course_id)->first();
            if ($c && !empty($c->name)) {
                $courseTitle = (string) $c->name;
            }
        }

        $turnsPayload = json_decode((string) ($session->turns_json ?? '{}'), true);
        if (!is_array($turnsPayload)) {
            $turnsPayload = [];
        }
        $round1 = is_array($turnsPayload['round1'] ?? null) ? $turnsPayload['round1'] : [];
        $followups = is_array($turnsPayload['followups'] ?? null) ? array_values($turnsPayload['followups']) : [];
        $nextTurnNumber = count($followups) + 2;

        $gaps = json_decode((string) ($session->gaps_json ?? '[]'), true);
        if (!is_array($gaps)) {
            $gaps = [];
        }

        $aiUrl = rtrim((string) env('AI_SERVICE_URL', 'http://127.0.0.1:8001'), '/');
        $aiApiPrefix = str_contains($aiUrl, '/api/v1') ? $aiUrl : "{$aiUrl}/api/v1";

        $audioFile = $request->file('audio_file');
        $origAudioName = $audioFile->getClientOriginalName() ?: "oral_round_{$nextTurnNumber}.m4a";
        if (!str_contains($origAudioName, '.')) {
            $origAudioName .= '.m4a';
        }

        try {
            $resp = Http::timeout(300)
                ->attach('audio_file', fopen($audioFile->getRealPath(), 'r'), $origAudioName)
                ->post("{$aiApiPrefix}/pipeline/feynman-oral-followup", [
                    'document_text' => $docText,
                    'current_question' => $currentQuestion,
                    'document_title' => (string) $session->document_title,
                    'course_title' => $courseTitle,
                    'turn_number' => $nextTurnNumber,
                    'previous_mastery_score' => (int) ($session->mastery_score ?? 60),
                    'previous_turns_json' => json_encode($followups, JSON_UNESCAPED_UNICODE),
                    'language' => $validated['language'] ?? 'auto',
                ]);

            if (!$resp->successful()) {
                return response()->json([
                    'error' => 'AI Service không thể chấm câu trả lời vấn đáp lúc này.',
                    'detail' => $resp->body(),
                ], $resp->status());
            }

            $res = $resp->json();
            $answerScore = max(0, min(100, (int) ($res['answer_score'] ?? 0)));
            $updatedMastery = max(0, min(100, (int) ($res['updated_mastery_score'] ?? $session->mastery_score)));
            $modelAnswer = (string) ($res['model_answer_summary'] ?? '');

            $newTurn = [
                'turn_number' => $nextTurnNumber,
                'question_asked' => $currentQuestion,
                'student_transcript' => (string) ($res['student_transcript'] ?? ''),
                'duration_sec' => (float) ($res['duration_sec'] ?? 0.0),
                'answer_score' => $answerScore,
                'verdict_badge' => (string) ($res['verdict_badge'] ?? ''),
                'lecturer_feedback' => (string) ($res['lecturer_feedback'] ?? ''),
                'model_answer_summary' => $modelAnswer,
            ];
            $followups[] = $newTurn;
            $turnsPayload['round1'] = $round1;
            $turnsPayload['followups'] = $followups;

            // Cập nhật trạng thái lỗ hổng trong phiên để đồng bộ sang Exam Readiness Heatmap
            $resolvedNeedle = mb_strtolower(trim((string) ($res['resolved_gap_headline'] ?? '')));
            if ($resolvedNeedle !== '' || $answerScore >= 80) {
                $qLower = mb_strtolower($currentQuestion);
                foreach ($gaps as &$g) {
                    if (!empty($g['resolved'])) {
                        continue;
                    }
                    $gh = mb_strtolower(trim((string) ($g['headline'] ?? '')));
                    if ($resolvedNeedle !== '' && $gh !== '' && (str_contains($gh, $resolvedNeedle) || str_contains($resolvedNeedle, $gh))) {
                        $g['resolved'] = true;
                        break;
                    }
                    if ($answerScore >= 80 && $gh !== '' && str_contains($qLower, mb_substr($gh, 0, min(12, mb_strlen($gh))))) {
                        $g['resolved'] = true;
                        break;
                    }
                }
                unset($g);
            }

            $missedHeadline = trim((string) ($res['missed_point_headline'] ?? ''));
            if ($answerScore < 75 && $missedHeadline !== '') {
                $missedSlide = !empty($res['missed_slide_number']) && (int) $res['missed_slide_number'] > 0
                    ? (int) $res['missed_slide_number']
                    : $this->inferSlideNumberFromDocumentText("{$missedHeadline} {$currentQuestion} {$modelAnswer}", $docText);
                $gaps[] = [
                    'issue_type' => 'oral_defense',
                    'headline' => $missedHeadline,
                    'correction' => $modelAnswer !== '' ? $modelAnswer : (string) ($res['lecturer_feedback'] ?? ''),
                    'slide_number' => $missedSlide,
                    'resolved' => false,
                ];
            }

            $nextQ = (string) ($res['next_socratic_question'] ?? '');
            $nextHint = (string) ($res['next_socratic_hint'] ?? '');

            DB::table('feynman_sessions')->where('id', $sessionId)->update([
                'mastery_score' => $updatedMastery,
                'turn_count' => $nextTurnNumber,
                'gaps_json' => json_encode($gaps, JSON_UNESCAPED_UNICODE),
                'turns_json' => json_encode($turnsPayload, JSON_UNESCAPED_UNICODE),
                'current_socratic_question' => $nextQ,
                'current_socratic_hint' => $nextHint,
                'updated_at' => now(),
            ]);

            $activeGaps = array_values(array_filter($gaps, fn ($g) => empty($g['resolved'])));

            return response()->json([
                'status' => 'success',
                'session_id' => $sessionId,
                'turn_count' => $nextTurnNumber,
                'document_title' => (string) $session->document_title,
                'student_transcript' => (string) ($round1['student_transcript'] ?? $newTurn['student_transcript']),
                'duration_sec' => (float) ($round1['duration_sec'] ?? $newTurn['duration_sec']),
                'mastery_score' => $updatedMastery,
                'verdict_title' => (string) ($round1['verdict_title'] ?? $newTurn['verdict_badge']),
                'overall_feedback' => (string) ($round1['overall_feedback'] ?? $newTurn['lecturer_feedback']),
                'correct_points' => is_array($round1['correct_points'] ?? null) ? $round1['correct_points'] : [],
                'gaps_or_misconceptions' => $activeGaps,
                'socratic_question' => $nextQ,
                'socratic_hint_answer' => $nextHint,
                'oral_turns' => $followups,
                'covered_slides' => is_array($round1['covered_slides'] ?? null) ? $round1['covered_slides'] : [],
                'total_slides' => (int) ($round1['total_slides'] ?? 0),
                'coverage_percent' => (int) ($round1['coverage_percent'] ?? 100),
                'scope_mode' => (string) ($round1['scope_mode'] ?? 'auto'),
                'uncovered_hint' => (string) ($round1['uncovered_hint'] ?? ''),
            ]);
        } catch (\Throwable $e) {
            Log::error('replyFeynmanOralQuestion error: ' . $e->getMessage());
            return response()->json([
                'error' => 'Lỗi kết nối AI Service khi chấm câu trả lời vấn đáp.',
                'message' => $e->getMessage(),
            ], 500);
        }
    }

    /**
     * =========================================================================
     * 9. KHO ĐỀ TRẮC NGHIỆM ÔN TẬP THEO MÔN HỌC (COURSE QUIZ BANK)
     * =========================================================================
     */
    private function recommendedQuizMinutes(int $questionCount): int
    {
        return match (true) {
            $questionCount <= 10 => 10,
            $questionCount <= 15 => 15,
            $questionCount <= 30 => 35,
            default => 50,
        };
    }

    /**
     * Thu thập tín hiệu nhiệt trên từng slide ("lectureId:slideNo" => ['heat' => int, 'reasons' => string[]])
     * từ 3 nguồn thật: khối Chưa hiểu, câu Quiz sai/sai lặp lại, ý Feynman/vấn đáp chưa giải quyết.
     */
    private function collectCourseSlideHeatSignals(int $courseId, array $lectureIds): array
    {
        $signals = [];
        $addSignal = function (int $lecId, int $slideNo, int $baseHeat, string $reason) use (&$signals): void {
            if ($lecId <= 0 || $slideNo <= 0) {
                return;
            }
            $key = "{$lecId}:{$slideNo}";
            if (!isset($signals[$key])) {
                $signals[$key] = [
                    'heat' => $baseHeat,
                    'reasons' => [$reason],
                ];
            } else {
                $signals[$key]['heat'] = min(99, max($signals[$key]['heat'], $baseHeat) + 10);
                if (!in_array($reason, $signals[$key]['reasons'], true)) {
                    $signals[$key]['reasons'][] = $reason;
                }
            }
        };

        if (!empty($lectureIds) && Schema::hasTable('lecture_slide_blocks')) {
            $confused = DB::table('lecture_slide_blocks')
                ->whereIn('lecture_id', $lectureIds)
                ->where('is_confused', true)
                ->get(['lecture_id', 'slide_page']);
            foreach ($confused as $cb) {
                $addSignal((int) $cb->lecture_id, max(1, (int) $cb->slide_page), 42, 'Chưa hiểu');
            }
        }

        if (Schema::hasTable('course_quizzes') && Schema::hasTable('course_quiz_questions')) {
            $hasWrongCol = Schema::hasColumn('course_quiz_questions', 'wrong_count');
            $hasQLecCol = Schema::hasColumn('course_quiz_questions', 'lecture_id');
            $selectCols = [
                'q.slide_number',
                'q.is_last_correct',
                'cq.lecture_id as quiz_lecture_id',
                $hasWrongCol ? 'q.wrong_count' : DB::raw('0 as wrong_count'),
                $hasQLecCol ? 'q.lecture_id as question_lecture_id' : DB::raw('NULL as question_lecture_id'),
            ];
            $quizRows = DB::table('course_quiz_questions as q')
                ->join('course_quizzes as cq', 'cq.id', '=', 'q.quiz_id')
                ->where('cq.course_id', $courseId)
                ->where(function ($query) use ($hasWrongCol) {
                    $query->where('q.is_last_correct', false);
                    if ($hasWrongCol) {
                        $query->orWhere('q.wrong_count', '>=', 2);
                    }
                })
                ->get($selectCols);
            foreach ($quizRows as $qr) {
                $lecId = $qr->question_lecture_id !== null
                    ? (int) $qr->question_lecture_id
                    : ($qr->quiz_lecture_id !== null ? (int) $qr->quiz_lecture_id : ($lectureIds[0] ?? 0));
                $sNo = max(1, (int) ($qr->slide_number ?? 1));
                $wCount = max(0, (int) ($qr->wrong_count ?? 0));
                $stillWrong = ($qr->is_last_correct === 0 || $qr->is_last_correct === false);
                $heat = $stillWrong ? min(92, 38 + min(36, 15 * max(1, $wCount))) : 28;
                $reason = $stillWrong
                    ? ($wCount >= 2 ? "Sai Quiz {$wCount} lần" : 'Sai Quiz')
                    : "Từng sai {$wCount} lần";
                $addSignal($lecId, $sNo, $heat, $reason);
            }
        }

        if (Schema::hasTable('feynman_sessions')) {
            $sessions = DB::table('feynman_sessions')
                ->where('course_id', $courseId)
                ->orderByDesc('id')
                ->limit(15)
                ->get(['lecture_id', 'gaps_json']);
            foreach ($sessions as $fs) {
                $gaps = json_decode((string) ($fs->gaps_json ?? '[]'), true);
                if (!is_array($gaps)) {
                    continue;
                }
                $lecId = $fs->lecture_id !== null ? (int) $fs->lecture_id : ($lectureIds[0] ?? 0);
                foreach ($gaps as $gap) {
                    if (!empty($gap['resolved'])) {
                        continue;
                    }
                    $sNo = max(1, (int) ($gap['slide_number'] ?? 1));
                    $issueType = (string) ($gap['issue_type'] ?? 'missing');
                    $heat = match ($issueType) {
                        'misconception' => 44,
                        'oral_defense' => 40,
                        default => 34,
                    };
                    $reason = match ($issueType) {
                        'misconception' => 'Hiểu nhầm Feynman',
                        'oral_defense' => 'Lúng túng vấn đáp',
                        default => 'Bỏ sót Feynman',
                    };
                    $addSignal($lecId, $sNo, $heat, $reason);
                }
            }
        }

        return $signals;
    }

    private function formatQuizRecord(object $quiz, ?string $lectureTitle = null, bool $includeQuestions = true): array
    {
        $questions = [];
        if ($includeQuestions && Schema::hasTable('course_quiz_questions')) {
            $qRows = DB::table('course_quiz_questions')
                ->where('quiz_id', $quiz->id)
                ->orderBy('order_index')
                ->orderBy('id')
                ->get();

            $qLecIds = [];
            foreach ($qRows as $qr) {
                if (property_exists($qr, 'lecture_id') && $qr->lecture_id !== null) {
                    $qLecIds[] = (int) $qr->lecture_id;
                }
            }
            $qLecIds = array_values(array_unique($qLecIds));
            $qLecTitleMap = !empty($qLecIds)
                ? DB::table('lectures')->whereIn('id', $qLecIds)->pluck('title', 'id')->all()
                : [];

            foreach ($qRows as $qr) {
                $opts = json_decode((string) ($qr->options_json ?? '[]'), true);
                if (!is_array($opts)) {
                    $opts = [];
                }
                $qLecId = (property_exists($qr, 'lecture_id') && $qr->lecture_id !== null)
                    ? (int) $qr->lecture_id
                    : ($quiz->lecture_id !== null ? (int) $quiz->lecture_id : null);
                $qLecTitle = ($qLecId !== null && isset($qLecTitleMap[$qLecId]))
                    ? (string) $qLecTitleMap[$qLecId]
                    : ($qLecId !== null && $quiz->lecture_id !== null && $qLecId === (int) $quiz->lecture_id ? $lectureTitle : null);

                $questions[] = [
                    'id' => (int) $qr->id,
                    'lecture_id' => $qLecId,
                    'lecture_title' => $qLecTitle,
                    'order_index' => (int) $qr->order_index,
                    'question_text' => (string) $qr->question_text,
                    'options' => array_values(array_map('strval', $opts)),
                    'correct_index' => (int) $qr->correct_index,
                    'explanation' => (string) ($qr->explanation ?? ''),
                    'slide_number' => $qr->slide_number !== null ? (int) $qr->slide_number : null,
                    'difficulty_tag' => (string) ($qr->difficulty_tag ?: 'comprehension'),
                    'last_selected_index' => $qr->last_selected_index !== null ? (int) $qr->last_selected_index : null,
                    'is_last_correct' => $qr->is_last_correct !== null ? (bool) $qr->is_last_correct : null,
                    'wrong_count' => property_exists($qr, 'wrong_count') && $qr->wrong_count !== null ? (int) $qr->wrong_count : 0,
                ];
            }
        }

        $qCount = (int) $quiz->question_count;
        $cogLevel = property_exists($quiz, 'cognitive_level') && $quiz->cognitive_level
            ? (string) $quiz->cognitive_level
            : 'exam_standard';
        $timeLimit = property_exists($quiz, 'time_limit_minutes') && $quiz->time_limit_minutes !== null
            ? (int) $quiz->time_limit_minutes
            : $this->recommendedQuizMinutes($qCount);

        return [
            'id' => (int) $quiz->id,
            'course_id' => (int) $quiz->course_id,
            'lecture_id' => $quiz->lecture_id !== null ? (int) $quiz->lecture_id : null,
            'lecture_title' => $lectureTitle,
            'title' => (string) $quiz->title,
            'source_label' => (string) ($quiz->source_label ?? ''),
            'cognitive_level' => $cogLevel,
            'question_count' => $qCount,
            'time_limit_minutes' => $timeLimit,
            'attempt_count' => (int) $quiz->attempt_count,
            'last_score_percent' => $quiz->last_score_percent !== null ? (int) $quiz->last_score_percent : null,
            'best_score_percent' => $quiz->best_score_percent !== null ? (int) $quiz->best_score_percent : null,
            'last_correct_count' => $quiz->last_correct_count !== null ? (int) $quiz->last_correct_count : null,
            'last_attempted_at' => $quiz->last_attempted_at ? (string) $quiz->last_attempted_at : null,
            'created_at' => $quiz->created_at ? (string) $quiz->created_at : null,
            'questions' => $questions,
        ];
    }

    private function buildFallbackQuizQuestions(
        string $scopeTitle,
        array $slidesPayload,
        int $targetCount,
        string $cognitiveLevel = 'exam_standard'
    ): array {
        $pool = array_values(array_filter(
            $slidesPayload,
            fn ($s) => trim((string) ($s['text'] ?? '')) !== '' || !empty($s['notes'])
        ));
        if (empty($pool)) {
            $pool = [[
                'lecture_id' => null,
                'lecture_title' => $scopeTitle,
                'slide_number' => 1,
                'title' => $scopeTitle,
                'text' => "Nội dung trọng tâm của {$scopeTitle}.",
                'notes' => [],
                'is_confused' => false,
                'heat_score' => 0,
            ]];
        }

        // Ưu tiên các slide nóng lên đầu vòng lặp fallback
        usort($pool, fn ($a, $b) => ((int) ($b['heat_score'] ?? 0)) <=> ((int) ($a['heat_score'] ?? 0)));

        $tags = [];
        if (in_array($cognitiveLevel, ['comprehension', 'application', 'high_application'], true)) {
            $tags = array_fill(0, $targetCount, $cognitiveLevel);
        } else {
            $nComp = (int) round($targetCount * 0.40);
            $nHigh = (int) round($targetCount * 0.20);
            $nApp = max(0, $targetCount - $nComp - $nHigh);
            $tags = array_merge(
                array_fill(0, $nComp, 'comprehension'),
                array_fill(0, $nApp, 'application'),
                array_fill(0, $nHigh, 'high_application')
            );
        }

        $compTemplates = [
            'Nhận định nào sau đây phản ánh đúng nhất khái niệm ở %s (%s)?',
            'Phát biểu nào mô tả chuẩn xác nội dung trọng tâm tại %s (%s)?',
        ];
        $appTemplates = [
            'Khi áp dụng kiến thức từ %s (%s) vào tình huống thực tế, lựa chọn nào đúng?',
            'Vận dụng quy tắc/công thức nêu ở %s (%s), kết luận nào chính xác nhất?',
        ];
        $highTemplates = [
            'Phân tích bẫy tư duy và điều kiện biên tại %s (%s): phát biểu nào vẫn ĐÚNG?',
            'Tổng hợp nội dung ở %s (%s), lỗi sai nào cần tránh khi làm bài thi?',
        ];

        $generated = [];
        $poolCount = count($pool);
        for ($i = 0; $i < $targetCount; $i++) {
            $sl = $pool[$i % $poolCount];
            $pNum = max(1, (int) ($sl['slide_number'] ?? 1));
            $lecId = isset($sl['lecture_id']) && $sl['lecture_id'] !== null ? (int) $sl['lecture_id'] : null;
            $lecTitle = trim((string) ($sl['lecture_title'] ?? ''));
            $sTitle = trim((string) ($sl['title'] ?? "Trang {$pNum}"));
            $loc = $lecTitle !== '' ? "Trang {$pNum} ({$lecTitle})" : "Trang {$pNum}";
            $tag = $tags[$i] ?? 'comprehension';

            $hintPool = [];
            foreach (($sl['notes'] ?? []) as $n) {
                $t = trim((string) $n);
                if ($t !== '') {
                    $hintPool[] = $t;
                }
            }
            foreach (explode("\n", (string) ($sl['text'] ?? '')) as $ln) {
                $t = trim($ln);
                if ($t !== '') {
                    $hintPool[] = $t;
                }
            }
            $rawFact = !empty($hintPool) ? $hintPool[$i % count($hintPool)] : $sTitle;
            $fact = mb_substr($rawFact, 0, 145);

            $templates = match ($tag) {
                'application' => $appTemplates,
                'high_application' => $highTemplates,
                default => $compTemplates,
            };
            $stem = sprintf($templates[$i % count($templates)], $loc, mb_substr($sTitle, 0, 90));
            if ($i >= $poolCount) {
                $roundNo = intdiv($i, $poolCount) + 1;
                $stem .= " (Ý #{$roundNo})";
            }

            $opts = [
                $fact,
                "Không có mối liên hệ nào với nội dung tại {$loc}",
                "Chỉ đúng khi bỏ qua các ràng buộc nêu trong {$sTitle}",
                "Là phát biểu trái ngược với định nghĩa trong {$scopeTitle}",
            ];
            $shift = $i % 4;
            $rotated = [];
            for ($k = 0; $k < 4; $k++) {
                $rotated[($k + $shift) % 4] = $opts[$k];
            }
            ksort($rotated);

            $generated[] = [
                'lecture_id' => $lecId,
                'question_text' => $stem,
                'options' => array_values($rotated),
                'correct_index' => $shift,
                'explanation' => "Căn cứ nội dung {$loc}: {$fact}",
                'slide_number' => $pNum,
                'difficulty_tag' => $tag,
            ];
        }
        return $generated;
    }

    public function generateCourseQuiz(Request $request, int $courseId)
    {
        if (!Schema::hasTable('course_quizzes') || !Schema::hasTable('course_quiz_questions')) {
            return response()->json(['error' => 'Bảng course_quizzes chưa được tạo. Hãy chạy php artisan migrate.'], 500);
        }

        $course = DB::table('courses')->where('id', $courseId)->first();
        if (!$course) {
            return response()->json(['error' => 'Không tìm thấy môn học.'], 404);
        }

        $validated = $request->validate([
            'question_count' => 'nullable|integer|min:3|max:45',
            'cognitive_level' => 'nullable|string|in:exam_standard,comprehension,application,high_application',
            'scope' => 'nullable|string|in:single,selected,course',
            'lecture_ids' => 'nullable|array',
            'lecture_ids.*' => 'integer',
            'prioritize_heatmap' => 'nullable|boolean',
        ]);

        $questionCount = (int) ($validated['question_count'] ?? 10);
        $cognitiveLevel = (string) ($validated['cognitive_level'] ?? 'exam_standard');
        $scopeMode = (string) ($validated['scope'] ?? 'course');
        $prioritizeHeatmap = array_key_exists('prioritize_heatmap', $validated)
            ? (bool) $validated['prioritize_heatmap']
            : true;
        $requestedIds = array_values(array_unique(array_map('intval', $validated['lecture_ids'] ?? [])));

        return $this->generateQuizInternal(
            $courseId,
            $requestedIds,
            $questionCount,
            $cognitiveLevel,
            $prioritizeHeatmap,
            $scopeMode
        );
    }

    public function generateLectureQuiz(Request $request, int $lectureId)
    {
        if (!Schema::hasTable('course_quizzes') || !Schema::hasTable('course_quiz_questions')) {
            return response()->json(['error' => 'Bảng course_quizzes chưa được tạo. Hãy chạy php artisan migrate.'], 500);
        }

        $lecture = DB::table('lectures')->where('id', $lectureId)->first();
        if (!$lecture) {
            return response()->json(['error' => 'Không tìm thấy bài giảng.'], 404);
        }

        $validated = $request->validate([
            'question_count' => 'nullable|integer|min:3|max:45',
            'cognitive_level' => 'nullable|string|in:exam_standard,comprehension,application,high_application',
            'scope' => 'nullable|string|in:single,selected,course',
            'lecture_ids' => 'nullable|array',
            'lecture_ids.*' => 'integer',
            'prioritize_heatmap' => 'nullable|boolean',
        ]);

        $questionCount = (int) ($validated['question_count'] ?? 10);
        $cognitiveLevel = (string) ($validated['cognitive_level'] ?? 'exam_standard');
        $scopeMode = (string) ($validated['scope'] ?? 'single');
        $prioritizeHeatmap = array_key_exists('prioritize_heatmap', $validated)
            ? (bool) $validated['prioritize_heatmap']
            : true;
        $requestedIds = array_values(array_unique(array_map('intval', $validated['lecture_ids'] ?? [])));
        if ($scopeMode === 'single' && empty($requestedIds)) {
            $requestedIds = [$lectureId];
        }

        return $this->generateQuizInternal(
            (int) $lecture->course_id,
            $requestedIds,
            $questionCount,
            $cognitiveLevel,
            $prioritizeHeatmap,
            $scopeMode
        );
    }

    private function generateQuizInternal(
        int $courseId,
        array $targetLectureIds,
        int $questionCount,
        string $cognitiveLevel,
        bool $prioritizeHeatmap,
        string $scopeMode
    ) {
        @set_time_limit(360);

        $course = DB::table('courses')->where('id', $courseId)->first();
        $courseTitle = $course ? (string) $course->name : 'Môn học';

        $lecQuery = DB::table('lectures')->where('course_id', $courseId)->orderBy('id');
        if ($scopeMode !== 'course' && !empty($targetLectureIds)) {
            $lecQuery->whereIn('id', $targetLectureIds);
        }
        $targetLectures = $lecQuery->get();
        if ($targetLectures->isEmpty()) {
            return response()->json(['error' => 'Môn học chưa có bài giảng nào để tạo đề. Hãy thêm ít nhất 1 bài học trước.'], 422);
        }

        $resolvedLecIds = $targetLectures->pluck('id')->map(fn ($id) => (int) $id)->all();
        $validLecIdSet = array_fill_keys($resolvedLecIds, true);
        $lectureTitleMap = [];
        foreach ($targetLectures as $l) {
            $lectureTitleMap[(int) $l->id] = (string) $l->title;
        }

        $isSingleLecture = count($targetLectures) === 1;
        $singleLectureId = $isSingleLecture ? $resolvedLecIds[0] : null;
        $scopeTitle = $isSingleLecture
            ? (string) $targetLectures->first()->title
            : "Tổng hợp {$courseTitle} (" . count($targetLectures) . " bài)";

        // Tín hiệu vùng nóng Heatmap trên các bài được chọn
        $heatSignals = $prioritizeHeatmap
            ? $this->collectCourseSlideHeatSignals($courseId, $resolvedLecIds)
            : [];

        $blocksAll = DB::table('lecture_slide_blocks')
            ->whereIn('lecture_id', $resolvedLecIds)
            ->orderBy('lecture_id')
            ->orderBy('slide_page')
            ->orderBy('block_index')
            ->get()
            ->groupBy('lecture_id');

        $notesAll = DB::table('inline_block_notes')
            ->whereIn('lecture_id', $resolvedLecIds)
            ->get()
            ->groupBy('lecture_id');

        $slidesPayload = [];
        $hotspotSlidesCount = 0;

        foreach ($targetLectures as $lec) {
            $lId = (int) $lec->id;
            $lTitle = (string) $lec->title;
            $lecBlocks = ($blocksAll->get($lId) ?? collect())->groupBy('slide_page');
            $lecNotesByBlock = ($notesAll->get($lId) ?? collect())->groupBy('block_id');

            foreach ($lecBlocks as $pageNum => $bList) {
                $pNum = max(1, (int) $pageNum);
                $first = $bList->first();
                $pTitle = $first ? trim((string) $first->original_slide_text) : "Trang {$pNum}";
                $pText = $bList->pluck('original_slide_text')->implode("\n");
                $isConfused = $bList->contains(fn ($b) => (bool) $b->is_confused);
                $pageNotes = [];
                foreach ($bList as $blk) {
                    foreach (($lecNotesByBlock->get($blk->block_id) ?? collect()) as $n) {
                        $pageNotes[] = trim((string) $n->explanation_text);
                    }
                }
                $hKey = "{$lId}:{$pNum}";
                $hData = $heatSignals[$hKey] ?? ['heat' => ($isConfused ? 42 : 0), 'reasons' => ($isConfused ? ['Chưa hiểu'] : [])];
                $hScore = (int) ($hData['heat'] ?? 0);
                if ($hScore >= 28 || $isConfused) {
                    $hotspotSlidesCount++;
                }

                $slidesPayload[] = [
                    'lecture_id' => $lId,
                    'lecture_title' => $lTitle,
                    'slide_number' => $pNum,
                    'title' => mb_substr($pTitle, 0, 140),
                    'text' => mb_substr($pText, 0, 900),
                    'notes' => array_slice(array_values(array_filter($pageNotes)), 0, 5),
                    'is_confused' => $isConfused,
                    'heat_score' => $hScore,
                    'heat_reasons' => array_values($hData['reasons'] ?? []),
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

        $quizTitle = $isSingleLecture
            ? "Ôn tập ({$questionCount} câu): {$scopeTitle}"
            : "Đề tổng hợp {$courseTitle} ({$questionCount} câu)";
        $questions = [];
        try {
            $resp = Http::timeout(240)->post("{$aiUrl}/pipeline/quizzes/generate", [
                'course_title' => $courseTitle,
                'lecture_title' => $scopeTitle,
                'question_count' => $questionCount,
                'cognitive_level' => $cognitiveLevel,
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
            Log::warning("generateQuizInternal AI fallback for course #{$courseId}: " . $e->getMessage());
        }

        if (empty($questions)) {
            $questions = $this->buildFallbackQuizQuestions($scopeTitle, $slidesPayload, $questionCount, $cognitiveLevel);
        }

        $hasCogCol = Schema::hasColumn('course_quizzes', 'cognitive_level');
        $hasTimeCol = Schema::hasColumn('course_quizzes', 'time_limit_minutes');
        $hasQLecCol = Schema::hasColumn('course_quiz_questions', 'lecture_id');

        $quizId = DB::transaction(function () use (
            $courseId,
            $singleLectureId,
            $resolvedLecIds,
            $validLecIdSet,
            $targetLectures,
            $scopeMode,
            $scopeTitle,
            $quizTitle,
            $questions,
            $cognitiveLevel,
            $hotspotSlidesCount,
            $prioritizeHeatmap,
            $hasCogCol,
            $hasTimeCol,
            $hasQLecCol
        ) {
            $cleanTitle = mb_substr(trim($quizTitle) ?: "Ôn tập: {$scopeTitle}", 0, 240);
            $lecCount = count($targetLectures);
            if ($lecCount === 1 && $singleLectureId !== null) {
                $sourceLabel = "Bài #{$singleLectureId} • {$scopeTitle}";
            } elseif ($scopeMode === 'course') {
                $sourceLabel = "Tổng hợp cả môn ({$lecCount} bài)";
            } else {
                $sourceLabel = "Tổng hợp {$lecCount} bài chọn lọc";
            }
            if ($prioritizeHeatmap && $hotspotSlidesCount > 0) {
                $sourceLabel .= ' • Ưu tiên vùng nóng';
            }
            $sourceLabel = mb_substr($sourceLabel, 0, 155);

            $quizInsert = [
                'course_id' => $courseId,
                'lecture_id' => $singleLectureId,
                'title' => $cleanTitle,
                'source_label' => $sourceLabel,
                'question_count' => count($questions),
                'attempt_count' => 0,
                'created_at' => now(),
                'updated_at' => now(),
            ];
            if ($hasCogCol) {
                $quizInsert['cognitive_level'] = $cognitiveLevel;
            }
            if ($hasTimeCol) {
                $quizInsert['time_limit_minutes'] = $this->recommendedQuizMinutes(count($questions));
            }
            $newQuizId = DB::table('course_quizzes')->insertGetId($quizInsert);

            $fallbackLecId = $singleLectureId ?? $resolvedLecIds[0];
            foreach (array_values($questions) as $idx => $q) {
                $opts = array_values(array_slice(array_map('strval', $q['options'] ?? []), 0, 4));
                while (count($opts) < 4) {
                    $opts[] = 'Phương án khác chưa đúng theo bài học';
                }
                $correctIdx = max(0, min(3, (int) ($q['correct_index'] ?? 0)));
                $slideNum = isset($q['slide_number']) && (int) $q['slide_number'] > 0 ? (int) $q['slide_number'] : 1;
                $rawTag = (string) ($q['difficulty_tag'] ?? 'comprehension');
                $diffTag = match ($rawTag) {
                    'core' => 'comprehension',
                    'exam_trap' => 'high_application',
                    'comprehension', 'application', 'high_application' => $rawTag,
                    default => 'comprehension',
                };

                $qRow = [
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
                ];
                if ($hasQLecCol) {
                    $candidateLecId = isset($q['lecture_id']) && $q['lecture_id'] !== null ? (int) $q['lecture_id'] : null;
                    $qRow['lecture_id'] = ($candidateLecId !== null && isset($validLecIdSet[$candidateLecId]))
                        ? $candidateLecId
                        : $fallbackLecId;
                }
                DB::table('course_quiz_questions')->insert($qRow);
            }

            return (int) $newQuizId;
        });

        $createdQuiz = DB::table('course_quizzes')->where('id', $quizId)->first();
        $singleTitle = $singleLectureId !== null ? ($lectureTitleMap[$singleLectureId] ?? null) : null;
        return response()->json(
            $this->formatQuizRecord($createdQuiz, $singleTitle, true),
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
            'answers' => 'present|array',
            'answers.*.question_id' => 'required|integer',
            'answers.*.selected_index' => 'required|integer|min:-1|max:3',
            'is_partial_retry' => 'nullable|boolean',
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
        $slideTotalByLec = [];
        $slideCorrectByLec = [];

        $hasWrongCountCol = Schema::hasColumn('course_quiz_questions', 'wrong_count');
        $hasQLecCol = Schema::hasColumn('course_quiz_questions', 'lecture_id');
        $isPartialRetry = $request->has('is_partial_retry')
            ? (bool) $request->input('is_partial_retry')
            : (count($answerMap) > 0 && count($answerMap) < $total);

        DB::transaction(function () use ($qRows, $answerMap, $quizId, $quiz, $total, $hasWrongCountCol, $hasQLecCol, $isPartialRetry, &$correctCount, &$slideTotalByLec, &$slideCorrectByLec) {
            foreach ($qRows as $qr) {
                $qId = (int) $qr->id;
                $wasAnsweredNow = array_key_exists($qId, $answerMap);
                $qLecId = ($hasQLecCol && $qr->lecture_id !== null)
                    ? (int) $qr->lecture_id
                    : ($quiz->lecture_id !== null ? (int) $quiz->lecture_id : 0);

                if ($isPartialRetry && !$wasAnsweredNow) {
                    $isCorrect = ($qr->is_last_correct !== null && (bool) $qr->is_last_correct);
                    if ($isCorrect) {
                        $correctCount++;
                    }
                    if ($qLecId > 0 && $qr->slide_number !== null && (int) $qr->slide_number > 0) {
                        $sKey = "{$qLecId}:" . ((int) $qr->slide_number);
                        $slideTotalByLec[$sKey] = ($slideTotalByLec[$sKey] ?? 0) + 1;
                        if ($isCorrect) {
                            $slideCorrectByLec[$sKey] = ($slideCorrectByLec[$sKey] ?? 0) + 1;
                        }
                    }
                    continue;
                }

                $selected = $wasAnsweredNow ? $answerMap[$qId] : -1;
                $isCorrect = ($selected >= 0 && $selected === (int) $qr->correct_index);
                if ($isCorrect) {
                    $correctCount++;
                }
                if ($qLecId > 0 && $qr->slide_number !== null && (int) $qr->slide_number > 0) {
                    $sKey = "{$qLecId}:" . ((int) $qr->slide_number);
                    $slideTotalByLec[$sKey] = ($slideTotalByLec[$sKey] ?? 0) + 1;
                    if ($isCorrect) {
                        $slideCorrectByLec[$sKey] = ($slideCorrectByLec[$sKey] ?? 0) + 1;
                    }
                }

                $updates = [
                    'last_selected_index' => $selected >= 0 ? $selected : null,
                    'is_last_correct' => $isCorrect,
                    'updated_at' => now(),
                ];
                if ($hasWrongCountCol && !$isCorrect) {
                    $prevWrong = property_exists($qr, 'wrong_count') ? (int) ($qr->wrong_count ?? 0) : 0;
                    $updates['wrong_count'] = $prevWrong + 1;
                }

                DB::table('course_quiz_questions')
                    ->where('id', $qId)
                    ->update($updates);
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

        if (Schema::hasTable('course_mindmap_leaves')) {
            if ($quiz->lecture_id && $scorePercent >= 80) {
                $affected = DB::table('course_mindmap_leaves')
                    ->where('course_id', $quiz->course_id)
                    ->where('lecture_id', $quiz->lecture_id)
                    ->where('is_mastered', false)
                    ->update(['is_mastered' => true, 'updated_at' => now()]);
                $mindmapUpdated = $affected > 0;
            } else {
                $masteredByLec = [];
                foreach ($slideTotalByLec as $sKey => $tCount) {
                    if ($tCount > 0 && ($slideCorrectByLec[$sKey] ?? 0) === $tCount) {
                        [$lecStr, $slideStr] = explode(':', $sKey);
                        $masteredByLec[(int) $lecStr][] = (int) $slideStr;
                    }
                }
                foreach ($masteredByLec as $mLecId => $mSlides) {
                    $affected = DB::table('course_mindmap_leaves')
                        ->where('course_id', $quiz->course_id)
                        ->where('lecture_id', $mLecId)
                        ->whereIn('slide_number', $mSlides)
                        ->where('is_mastered', false)
                        ->update(['is_mastered' => true, 'updated_at' => now()]);
                    if ($affected > 0) {
                        $mindmapUpdated = true;
                    }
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

    /**
     * =========================================================================
     * 10. BẢN ĐỒ NHIỆT LỖ HỔNG KIẾN THỨC TRƯỚC KỲ THI (EXAM READINESS HEATMAP)
     * =========================================================================
     * GET /api/v1/courses/{courseId}/exam-readiness
     */
    public function getCourseExamReadiness(int $courseId)
    {
        $course = DB::table('courses')->where('id', $courseId)->first();
        if (!$course) {
            return response()->json(['error' => 'Course not found'], 404);
        }

        $lectures = DB::table('lectures')
            ->where('course_id', $courseId)
            ->orderByDesc('id')
            ->get();
        $lectureIds = $lectures->pluck('id')->map(fn ($id) => (int) $id)->all();
        $lectureTitles = [];
        foreach ($lectures as $lec) {
            $lectureTitles[(int) $lec->id] = (string) $lec->title;
        }

        // Xây bản đồ (lecture_id, slide_page) -> earliest positive timestamp_start_sec từ inline_block_notes
        $slideTimestamps = [];
        if (!empty($lectureIds) && Schema::hasTable('inline_block_notes')) {
            $noteRows = DB::table('inline_block_notes')
                ->whereIn('lecture_id', $lectureIds)
                ->where('timestamp_start_sec', '>', 0)
                ->orderBy('timestamp_start_sec')
                ->get(['lecture_id', 'block_id', 'timestamp_start_sec']);
            foreach ($noteRows as $nr) {
                $bId = (string) ($nr->block_id ?? '');
                if (preg_match('/^(?:slide_|s)(\d+)_b(\d+)$/i', $bId, $m)) {
                    $key = ((int) $nr->lecture_id) . ':' . ((int) $m[1]);
                    $ts = (float) $nr->timestamp_start_sec;
                    if (!isset($slideTimestamps[$key]) || $ts < $slideTimestamps[$key]) {
                        $slideTimestamps[$key] = $ts;
                    }
                }
            }
        }

        $formatTs = function (float $sec): string {
            if ($sec <= 0.0) {
                return '';
            }
            $total = (int) floor($sec);
            return sprintf('%02d:%02d', intdiv($total, 60), $total % 60);
        };

        $rawItems = [];
        $slideSignals = []; // key "lecId:slideNo" => ['lecture_id'=>, 'slide_number'=>, 'heat'=>, 'count'=>, 'ts'=>]

        $registerSlide = function (int $lecId, int $slideNo, int $baseHeat) use (&$slideSignals, $slideTimestamps): void {
            if ($lecId <= 0 || $slideNo <= 0) {
                return;
            }
            $key = "{$lecId}:{$slideNo}";
            if (!isset($slideSignals[$key])) {
                $slideSignals[$key] = [
                    'lecture_id' => $lecId,
                    'slide_number' => $slideNo,
                    'heat' => $baseHeat,
                    'count' => 1,
                    'ts' => (float) ($slideTimestamps[$key] ?? 0.0),
                ];
            } else {
                // Cộng điểm nhiệt +10 cho mỗi tín hiệu bổ sung trên cùng 1 slide (tối đa 99)
                $slideSignals[$key]['heat'] = min(99, max($slideSignals[$key]['heat'], $baseHeat) + 10);
                $slideSignals[$key]['count'] += 1;
            }
        };

        $confusedCount = 0;
        $wrongQuizCount = 0;
        $feynmanGapCount = 0;

        // Tín hiệu 1: Khối nội dung sinh viên gắn cờ "Chưa hiểu"
        if (!empty($lectureIds) && Schema::hasTable('lecture_slide_blocks')) {
            $confusedBlocks = DB::table('lecture_slide_blocks')
                ->whereIn('lecture_id', $lectureIds)
                ->where('is_confused', true)
                ->orderByDesc('updated_at')
                ->get(['id', 'lecture_id', 'slide_page', 'original_slide_text']);
            foreach ($confusedBlocks as $cb) {
                $lecId = (int) $cb->lecture_id;
                $sNo = max(1, (int) $cb->slide_page);
                $ts = (float) ($slideTimestamps["{$lecId}:{$sNo}"] ?? 0.0);
                $confusedCount++;
                $registerSlide($lecId, $sNo, 42);
                $rawItems[] = [
                    'id' => "conf_{$cb->id}",
                    'source_type' => 'confused_block',
                    'base_heat' => 42,
                    'badge_label' => 'Gắn cờ Chưa hiểu',
                    'title' => mb_substr(trim((string) $cb->original_slide_text), 0, 120) ?: "Nội dung Trang {$sNo}",
                    'detail' => "Bạn đã đánh dấu đoạn này là Chưa hiểu ở Trang {$sNo}. Hãy đọc lại ghi chú và nghe lại đúng mốc giảng.",
                    'lecture_id' => $lecId,
                    'lecture_title' => $lectureTitles[$lecId] ?? "Bài #{$lecId}",
                    'slide_number' => $sNo,
                    'timestamp_sec' => round($ts, 2),
                    'timestamp_label' => $formatTs($ts),
                    'quiz_id' => null,
                ];
            }
        }

        // Tín hiệu 2: Câu hỏi Quiz làm sai hoặc sai lặp lại nhiều lần
        if (Schema::hasTable('course_quizzes') && Schema::hasTable('course_quiz_questions')) {
            $hasWrongCol = Schema::hasColumn('course_quiz_questions', 'wrong_count');
            $hasQLecCol = Schema::hasColumn('course_quiz_questions', 'lecture_id');
            $quizRows = DB::table('course_quiz_questions as q')
                ->join('course_quizzes as cq', 'cq.id', '=', 'q.quiz_id')
                ->where('cq.course_id', $courseId)
                ->where(function ($query) use ($hasWrongCol) {
                    $query->where('q.is_last_correct', false);
                    if ($hasWrongCol) {
                        $query->orWhere('q.wrong_count', '>=', 2);
                    }
                })
                ->select([
                    'q.id',
                    'q.quiz_id',
                    'q.question_text',
                    'q.explanation',
                    'q.slide_number',
                    'q.is_last_correct',
                    'cq.lecture_id',
                    'cq.title as quiz_title',
                    $hasWrongCol ? 'q.wrong_count' : DB::raw('0 as wrong_count'),
                    $hasQLecCol ? 'q.lecture_id as question_lecture_id' : DB::raw('NULL as question_lecture_id'),
                ])
                ->get();

            foreach ($quizRows as $qr) {
                $lecId = $qr->question_lecture_id !== null
                    ? (int) $qr->question_lecture_id
                    : ($qr->lecture_id !== null ? (int) $qr->lecture_id : ($lectureIds[0] ?? 0));
                $sNo = $qr->slide_number !== null && (int) $qr->slide_number > 0 ? (int) $qr->slide_number : 1;
                $wCount = max(0, (int) ($qr->wrong_count ?? 0));
                $stillWrong = ($qr->is_last_correct === 0 || $qr->is_last_correct === false);
                $ts = $lecId > 0 ? (float) ($slideTimestamps["{$lecId}:{$sNo}"] ?? 0.0) : 0.0;

                if ($stillWrong) {
                    $effectiveWrong = max(1, $wCount);
                    $heat = min(92, 38 + min(36, 15 * $effectiveWrong));
                    $badge = $effectiveWrong >= 2 ? "Sai Quiz {$effectiveWrong} lần" : 'Làm sai câu Quiz';
                    $wrongQuizCount++;
                } else {
                    $heat = 28;
                    $badge = "Từng sai {$wCount} lần";
                }

                $registerSlide($lecId, $sNo, $heat);
                $rawItems[] = [
                    'id' => "quiz_{$qr->id}",
                    'source_type' => 'wrong_quiz',
                    'base_heat' => $heat,
                    'badge_label' => $badge,
                    'title' => mb_substr(trim((string) $qr->question_text), 0, 130),
                    'detail' => trim((string) ($qr->explanation ?? '')) ?: "Thuộc bộ đề \"{$qr->quiz_title}\" (Trang {$sNo}).",
                    'lecture_id' => $lecId > 0 ? $lecId : null,
                    'lecture_title' => $lecId > 0 ? ($lectureTitles[$lecId] ?? (string) $qr->quiz_title) : (string) $qr->quiz_title,
                    'slide_number' => $sNo,
                    'timestamp_sec' => round($ts, 2),
                    'timestamp_label' => $formatTs($ts),
                    'quiz_id' => (int) $qr->quiz_id,
                ];
            }
        }

        // Tín hiệu 3: Ý bỏ sót / hiểu nhầm từ Feynman & các vòng vấn đáp Socratic chưa giải quyết
        if (Schema::hasTable('feynman_sessions')) {
            $sessions = DB::table('feynman_sessions')
                ->where('course_id', $courseId)
                ->orderByDesc('id')
                ->limit(15)
                ->get();
            foreach ($sessions as $fs) {
                $gaps = json_decode((string) ($fs->gaps_json ?? '[]'), true);
                if (!is_array($gaps)) {
                    continue;
                }
                $lecId = $fs->lecture_id !== null ? (int) $fs->lecture_id : ($lectureIds[0] ?? 0);
                foreach ($gaps as $gIdx => $gap) {
                    if (!empty($gap['resolved'])) {
                        continue;
                    }
                    $issueType = (string) ($gap['issue_type'] ?? 'missing');
                    $sNo = !empty($gap['slide_number']) && (int) $gap['slide_number'] > 0
                        ? (int) $gap['slide_number']
                        : 1;
                    $ts = $lecId > 0 ? (float) ($slideTimestamps["{$lecId}:{$sNo}"] ?? 0.0) : 0.0;
                    $heat = match ($issueType) {
                        'misconception' => 44,
                        'oral_defense' => 40,
                        default => 34,
                    };
                    $badge = match ($issueType) {
                        'misconception' => 'Hiểu nhầm Feynman',
                        'oral_defense' => 'Lúng túng vấn đáp',
                        default => 'Bỏ sót ý Feynman',
                    };
                    $feynmanGapCount++;
                    $registerSlide($lecId, $sNo, $heat);
                    $rawItems[] = [
                        'id' => "feyn_{$fs->id}_{$gIdx}",
                        'source_type' => 'feynman_gap',
                        'base_heat' => $heat,
                        'badge_label' => $badge,
                        'title' => trim((string) ($gap['headline'] ?? 'Ý còn thiếu khi tự giảng lại')),
                        'detail' => trim((string) ($gap['correction'] ?? '')) ?: "Cần xem lại trong tài liệu \"{$fs->document_title}\".",
                        'lecture_id' => $lecId > 0 ? $lecId : null,
                        'lecture_title' => $lecId > 0 ? ($lectureTitles[$lecId] ?? (string) $fs->document_title) : (string) $fs->document_title,
                        'slide_number' => $sNo,
                        'timestamp_sec' => round($ts, 2),
                        'timestamp_label' => $formatTs($ts),
                        'quiz_id' => null,
                    ];
                }
            }
        }

        // Áp dụng điểm nhiệt cộng dồn từ bản đồ slide & xếp hạng ưu tiên cao -> thấp
        $scoredItems = [];
        foreach ($rawItems as $item) {
            $lecId = (int) ($item['lecture_id'] ?? 0);
            $sNo = (int) ($item['slide_number'] ?? 1);
            $slideHeat = ($lecId > 0 && isset($slideSignals["{$lecId}:{$sNo}"]))
                ? (int) $slideSignals["{$lecId}:{$sNo}"]['heat']
                : (int) $item['base_heat'];
            $finalHeat = min(99, max((int) $item['base_heat'], $slideHeat));
            $severity = $finalHeat >= 65 ? 'critical' : ($finalHeat >= 38 ? 'warning' : 'safe');
            $item['heat_score'] = $finalHeat;
            $item['severity'] = $severity;
            unset($item['base_heat']);
            $scoredItems[] = $item;
        }

        usort($scoredItems, fn ($a, $b) => $b['heat_score'] <=> $a['heat_score']);
        $priorityItems = [];
        foreach (array_slice($scoredItems, 0, 10) as $idx => $it) {
            $it['rank'] = $idx + 1;
            $priorityItems[] = $it;
        }

        // Xây bản đồ nhiệt theo từng bài giảng
        $cellsByLecture = [];
        foreach ($slideSignals as $sig) {
            $lecId = (int) $sig['lecture_id'];
            $heat = (int) $sig['heat'];
            $lvl = $heat >= 65 ? 'critical' : ($heat >= 38 ? 'warning' : 'safe');
            $cellsByLecture[$lecId][] = [
                'slide_number' => (int) $sig['slide_number'],
                'heat_score' => $heat,
                'level' => $lvl,
                'signal_count' => (int) $sig['count'],
                'timestamp_sec' => round((float) $sig['ts'], 2),
                'timestamp_label' => $formatTs((float) $sig['ts']),
            ];
        }

        $lectureHeatmaps = [];
        foreach ($cellsByLecture as $lecId => $cells) {
            usort($cells, fn ($a, $b) => $a['slide_number'] <=> $b['slide_number']);
            $crit = count(array_filter($cells, fn ($c) => $c['level'] === 'critical'));
            $warn = count(array_filter($cells, fn ($c) => $c['level'] === 'warning'));
            $lectureHeatmaps[] = [
                'lecture_id' => (int) $lecId,
                'lecture_title' => $lectureTitles[$lecId] ?? "Bài #{$lecId}",
                'critical_count' => $crit,
                'warning_count' => $warn,
                'hot_slides' => $cells,
            ];
        }

        // Tính điểm sẵn sàng thi (0..100) dựa trên 3 tín hiệu thực + điểm Quiz/Feynman
        $totalPenalty = ($confusedCount * 8) + ($wrongQuizCount * 10) + ($feynmanGapCount * 6);
        $hasAnyActivity = ($confusedCount + $wrongQuizCount + $feynmanGapCount) > 0
            || !empty($lectureIds)
            || (Schema::hasTable('course_quizzes') && DB::table('course_quizzes')->where('course_id', $courseId)->exists());
        $readinessScore = $hasAnyActivity ? max(15, min(100, 100 - min(85, $totalPenalty))) : 100;
        $readinessLabel = match (true) {
            $confusedCount + $wrongQuizCount + $feynmanGapCount === 0 => 'Kiến thức rất vững vàng',
            $readinessScore >= 80 => 'Sẵn sàng tốt — rà nhanh vài mục nóng',
            $readinessScore >= 55 => 'Cần củng cố các lỗ hổng chính',
            default => 'Ưu tiên ôn kỹ trước khi thi',
        };

        return response()->json([
            'course_id' => $courseId,
            'course_name' => (string) $course->name,
            'readiness_score' => $readinessScore,
            'readiness_label' => $readinessLabel,
            'counts' => [
                'confused_count' => $confusedCount,
                'wrong_quiz_count' => $wrongQuizCount,
                'feynman_gap_count' => $feynmanGapCount,
                'hotspot_slides_count' => count($slideSignals),
            ],
            'lecture_heatmaps' => $lectureHeatmaps,
            'priority_items' => $priorityItems,
        ]);
    }
}
